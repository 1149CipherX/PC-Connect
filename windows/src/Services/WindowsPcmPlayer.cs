using System.Runtime.InteropServices;

namespace PcConnect.WindowsHost.Services;

/// <summary>
/// Lightweight Win32 winmm waveOut PCM16 streaming audio player (zero external dependencies)
/// used when receiving live Phone Audio chunks in Opposite Mode.
/// </summary>
public sealed class WindowsPcmPlayer : IDisposable
{
    private const int CallbackNull = 0;
    private const int WhdrDone = 0x00000001;
    private const int WhdrPrepared = 0x00000002;

    private readonly object _sync = new();
    private readonly List<PendingWaveBuffer> _active = new();
    private IntPtr _hWaveOut;
    private int _sampleRate;
    private int _channels;
    private int _bitsPerSample;
    private bool _disposed;

    public void PlayChunk(int sampleRate, int channels, int bitsPerSample, byte[] pcmBytes)
    {
        if (pcmBytes.Length == 0 || sampleRate <= 0 || channels <= 0) return;

        lock (_sync)
        {
            if (_disposed) return;

            if (_hWaveOut == IntPtr.Zero ||
                _sampleRate != sampleRate ||
                _channels != channels ||
                _bitsPerSample != bitsPerSample)
            {
                CloseDeviceInternal();
                if (!OpenDeviceInternal(sampleRate, channels, bitsPerSample))
                {
                    return;
                }
            }

            ReclaimCompletedBuffers();

            // Prevent unbounded latency queue buildup if packets arrive faster than playback.
            if (_active.Count > 24)
            {
                return;
            }

            var dataHandle = GCHandle.Alloc(pcmBytes, GCHandleType.Pinned);
            var hdr = new WaveHdr
            {
                lpData = dataHandle.AddrOfPinnedObject(),
                dwBufferLength = (uint)pcmBytes.Length,
                dwFlags = 0,
                dwLoops = 0,
            };
            var hdrPtr = Marshal.AllocHGlobal(Marshal.SizeOf<WaveHdr>());
            Marshal.StructureToPtr(hdr, hdrPtr, false);

            var prep = waveOutPrepareHeader(_hWaveOut, hdrPtr, (uint)Marshal.SizeOf<WaveHdr>());
            if (prep != 0)
            {
                Marshal.FreeHGlobal(hdrPtr);
                dataHandle.Free();
                return;
            }

            var wr = waveOutWrite(_hWaveOut, hdrPtr, (uint)Marshal.SizeOf<WaveHdr>());
            if (wr != 0)
            {
                waveOutUnprepareHeader(_hWaveOut, hdrPtr, (uint)Marshal.SizeOf<WaveHdr>());
                Marshal.FreeHGlobal(hdrPtr);
                dataHandle.Free();
                return;
            }

            _active.Add(new PendingWaveBuffer(hdrPtr, dataHandle));
        }
    }

    public void Stop()
    {
        lock (_sync)
        {
            CloseDeviceInternal();
        }
    }

    private bool OpenDeviceInternal(int sampleRate, int channels, int bitsPerSample)
    {
        var fmt = new WaveFormatEx
        {
            wFormatTag = 1, // WAVE_FORMAT_PCM
            nChannels = (ushort)Math.Clamp(channels, 1, 2),
            nSamplesPerSec = (uint)sampleRate,
            wBitsPerSample = (ushort)(bitsPerSample == 8 ? 8 : 16),
        };
        fmt.nBlockAlign = (ushort)(fmt.nChannels * (fmt.wBitsPerSample / 8));
        fmt.nAvgBytesPerSec = fmt.nSamplesPerSec * fmt.nBlockAlign;
        fmt.cbSize = 0;

        var res = waveOutOpen(out _hWaveOut, unchecked((uint)-1), ref fmt, IntPtr.Zero, IntPtr.Zero, CallbackNull);
        if (res != 0 || _hWaveOut == IntPtr.Zero)
        {
            _hWaveOut = IntPtr.Zero;
            return false;
        }

        _sampleRate = sampleRate;
        _channels = channels;
        _bitsPerSample = bitsPerSample;
        return true;
    }

    private void ReclaimCompletedBuffers()
    {
        if (_hWaveOut == IntPtr.Zero) return;
        for (var i = _active.Count - 1; i >= 0; i--)
        {
            var entry = _active[i];
            var hdr = Marshal.PtrToStructure<WaveHdr>(entry.HeaderPtr);
            if ((hdr.dwFlags & WhdrDone) != 0 || (hdr.dwFlags & WhdrPrepared) == 0)
            {
                waveOutUnprepareHeader(_hWaveOut, entry.HeaderPtr, (uint)Marshal.SizeOf<WaveHdr>());
                Marshal.FreeHGlobal(entry.HeaderPtr);
                if (entry.DataHandle.IsAllocated) entry.DataHandle.Free();
                _active.RemoveAt(i);
            }
        }
    }

    private void CloseDeviceInternal()
    {
        if (_hWaveOut != IntPtr.Zero)
        {
            try { waveOutReset(_hWaveOut); } catch { }
            foreach (var entry in _active)
            {
                try { waveOutUnprepareHeader(_hWaveOut, entry.HeaderPtr, (uint)Marshal.SizeOf<WaveHdr>()); } catch { }
                try { Marshal.FreeHGlobal(entry.HeaderPtr); } catch { }
                if (entry.DataHandle.IsAllocated) entry.DataHandle.Free();
            }
            _active.Clear();
            try { waveOutClose(_hWaveOut); } catch { }
            _hWaveOut = IntPtr.Zero;
        }
    }

    public void Dispose()
    {
        lock (_sync)
        {
            if (_disposed) return;
            _disposed = true;
            CloseDeviceInternal();
        }
    }

    private sealed record PendingWaveBuffer(IntPtr HeaderPtr, GCHandle DataHandle);

    [StructLayout(LayoutKind.Sequential, Pack = 1)]
    private struct WaveFormatEx
    {
        public ushort wFormatTag;
        public ushort nChannels;
        public uint nSamplesPerSec;
        public uint nAvgBytesPerSec;
        public ushort nBlockAlign;
        public ushort wBitsPerSample;
        public ushort cbSize;
    }

    [StructLayout(LayoutKind.Sequential)]
    private struct WaveHdr
    {
        public IntPtr lpData;
        public uint dwBufferLength;
        public uint dwBytesRecorded;
        public IntPtr dwUser;
        public int dwFlags;
        public uint dwLoops;
        public IntPtr lpNext;
        public IntPtr reserved;
    }

    [DllImport("winmm.dll")]
    private static extern int waveOutOpen(
        out IntPtr phwo,
        uint uDeviceID,
        ref WaveFormatEx pwfx,
        IntPtr dwCallback,
        IntPtr dwInstance,
        int fdwOpen);

    [DllImport("winmm.dll")]
    private static extern int waveOutPrepareHeader(IntPtr hwo, IntPtr pwh, uint cbwh);

    [DllImport("winmm.dll")]
    private static extern int waveOutWrite(IntPtr hwo, IntPtr pwh, uint cbwh);

    [DllImport("winmm.dll")]
    private static extern int waveOutUnprepareHeader(IntPtr hwo, IntPtr pwh, uint cbwh);

    [DllImport("winmm.dll")]
    private static extern int waveOutReset(IntPtr hwo);

    [DllImport("winmm.dll")]
    private static extern int waveOutClose(IntPtr hwo);
}
