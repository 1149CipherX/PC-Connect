using System.IO;
using System.Runtime.InteropServices;
using System.Windows;
using System.Windows.Media;
using System.Windows.Media.Imaging;

namespace PcConnect.WindowsHost.Services;

public sealed record CapturedFrame(int Width, int Height, byte[] JpegBytes);

/// <summary>
/// Captures the primary Windows desktop via Win32 GDI BitBlt and encodes JPEG frames via WPF PresentationCore.
/// </summary>
public sealed class WindowsScreenCaptureService : IScreenCaptureService
{
    private const int HorzRes = 8;
    private const int VertRes = 10;
    private const int DesktopVertRes = 117;
    private const int DesktopHorzRes = 118;
    private const int Srccopy = 0x00CC0020;
    private const int CaptureBlt = 0x40000000;
    private const uint DibRgbColors = 0;

    public Task<CapabilityStatus> GetStatusAsync(CancellationToken cancellationToken = default)
    {
        cancellationToken.ThrowIfCancellationRequested();
        return Task.FromResult(new CapabilityStatus(true, "Ready (GDI BitBlt JPEG encoder)"));
    }

    public CapturedFrame? CaptureFrame(int maxWidth = 1440, int jpegQuality = 65)
    {
        var desktopDc = GetDC(IntPtr.Zero);
        if (desktopDc == IntPtr.Zero)
        {
            return null;
        }

        var memDc = IntPtr.Zero;
        var hBitmap = IntPtr.Zero;
        var oldBitmap = IntPtr.Zero;

        try
        {
            var width = GetDeviceCaps(desktopDc, DesktopHorzRes);
            var height = GetDeviceCaps(desktopDc, DesktopVertRes);
            if (width <= 0 || height <= 0)
            {
                width = GetDeviceCaps(desktopDc, HorzRes);
                height = GetDeviceCaps(desktopDc, VertRes);
            }
            if (width <= 0 || height <= 0)
            {
                return null;
            }

            memDc = CreateCompatibleDC(desktopDc);
            hBitmap = CreateCompatibleBitmap(desktopDc, width, height);
            if (memDc == IntPtr.Zero || hBitmap == IntPtr.Zero)
            {
                return null;
            }

            oldBitmap = SelectObject(memDc, hBitmap);
            if (!BitBlt(memDc, 0, 0, width, height, desktopDc, 0, 0, Srccopy | CaptureBlt))
            {
                return null;
            }

            var stride = width * 4;
            var pixels = new byte[stride * height];
            var bmi = new BitmapInfo
            {
                bmiHeader = new BitmapInfoHeader
                {
                    biSize = (uint)Marshal.SizeOf<BitmapInfoHeader>(),
                    biWidth = width,
                    biHeight = -height, // top-down DIB
                    biPlanes = 1,
                    biBitCount = 32,
                    biCompression = 0, // BI_RGB
                },
            };

            var scanLines = GetDIBits(memDc, hBitmap, 0, (uint)height, pixels, ref bmi, DibRgbColors);
            if (scanLines == 0)
            {
                return null;
            }

            BitmapSource source = BitmapSource.Create(
                width,
                height,
                96,
                96,
                PixelFormats.Bgr32,
                null,
                pixels,
                stride);

            if (width > maxWidth && maxWidth > 0)
            {
                var scale = (double)maxWidth / width;
                source = new TransformedBitmap(source, new ScaleTransform(scale, scale));
                width = source.PixelWidth;
                height = source.PixelHeight;
            }

            var encoder = new JpegBitmapEncoder { QualityLevel = Math.Clamp(jpegQuality, 25, 95) };
            encoder.Frames.Add(BitmapFrame.Create(source));
            using var ms = new MemoryStream();
            encoder.Save(ms);
            return new CapturedFrame(width, height, ms.ToArray());
        }
        finally
        {
            if (oldBitmap != IntPtr.Zero && memDc != IntPtr.Zero)
            {
                SelectObject(memDc, oldBitmap);
            }
            if (hBitmap != IntPtr.Zero)
            {
                DeleteObject(hBitmap);
            }
            if (memDc != IntPtr.Zero)
            {
                DeleteDC(memDc);
            }
            ReleaseDC(IntPtr.Zero, desktopDc);
        }
    }

    [StructLayout(LayoutKind.Sequential)]
    private struct BitmapInfoHeader
    {
        public uint biSize;
        public int biWidth;
        public int biHeight;
        public ushort biPlanes;
        public ushort biBitCount;
        public uint biCompression;
        public uint biSizeImage;
        public int biXPelsPerMeter;
        public int biYPelsPerMeter;
        public uint biClrUsed;
        public uint biClrImportant;
    }

    [StructLayout(LayoutKind.Sequential)]
    private struct BitmapInfo
    {
        public BitmapInfoHeader bmiHeader;
        public uint bmiColors;
    }

    [DllImport("user32.dll")]
    private static extern IntPtr GetDC(IntPtr hWnd);

    [DllImport("user32.dll")]
    private static extern int ReleaseDC(IntPtr hWnd, IntPtr hDC);

    [DllImport("gdi32.dll")]
    private static extern int GetDeviceCaps(IntPtr hdc, int index);

    [DllImport("gdi32.dll")]
    private static extern IntPtr CreateCompatibleDC(IntPtr hdc);

    [DllImport("gdi32.dll")]
    private static extern bool DeleteDC(IntPtr hdc);

    [DllImport("gdi32.dll")]
    private static extern IntPtr CreateCompatibleBitmap(IntPtr hdc, int cx, int cy);

    [DllImport("gdi32.dll")]
    private static extern IntPtr SelectObject(IntPtr hdc, IntPtr h);

    [DllImport("gdi32.dll")]
    private static extern bool DeleteObject(IntPtr ho);

    [DllImport("gdi32.dll")]
    private static extern bool BitBlt(
        IntPtr hdcDest, int xDest, int yDest, int width, int height,
        IntPtr hdcSrc, int xSrc, int ySrc, int rop);

    [DllImport("gdi32.dll")]
    private static extern int GetDIBits(
        IntPtr hdc, IntPtr hbm, uint start, uint cLines,
        [Out] byte[] lpvBits, ref BitmapInfo lpbmi, uint usage);
}
