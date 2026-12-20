using System.Buffers.Binary;
using System.Runtime.InteropServices;

namespace PcConnect.WindowsHost.Services;

/// <summary>
/// Captures Windows system playback audio via WASAPI Loopback COM interop and emits 16-bit PCM chunks.
/// </summary>
public sealed class WindowsAudioCaptureService : IDisposable
{
    private static readonly Guid ClsidMmDeviceEnumerator = new("BCDE0395-E52F-467C-8E3D-C4579291692E");
    private static readonly Guid IidAudioClient = new("1CB9AD4C-DBFA-4c32-B178-C2F568A703B2");
    private static readonly Guid IidAudioCaptureClient = new("C8ADBD64-E71E-48a0-A4DE-185C395CD317");
    private static readonly Guid KsDataFormatSubTypeIeeeFloat = new("00000003-0000-0010-8000-00aa00389b71");
    private static readonly Guid KsDataFormatSubTypePcm = new("00000001-0000-0010-8000-00aa00389b71");

    private const int AudClntStreamFlagsLoopback = 0x00020000;
    private const int AudClntBufferFlagsSilent = 0x2;
    private const ushort WaveFormatPcm = 1;
    private const ushort WaveFormatIeeeFloat = 3;
    private const ushort WaveFormatExtensible = 0xFFFE;

    private CancellationTokenSource? _cts;
    private Thread? _thread;

    public void Start(Action<int, int, byte[]> onPcmChunk)
    {
        Stop();
        _cts = new CancellationTokenSource();
        var token = _cts.Token;
        _thread = new Thread(() => CaptureLoop(onPcmChunk, token))
        {
            IsBackground = true,
            Name = "PcConnect-WasapiLoopback",
        };
        _thread.SetApartmentState(ApartmentState.MTA);
        _thread.Start();
    }

    public void Stop()
    {
        _cts?.Cancel();
        try { _thread?.Join(500); } catch { }
        _cts?.Dispose();
        _cts = null;
        _thread = null;
    }

    public void Dispose() => Stop();

    private static void CaptureLoop(Action<int, int, byte[]> onPcmChunk, CancellationToken token)
    {
        IMMDeviceEnumerator? enumerator = null;
        IMMDevice? device = null;
        IAudioClient? audioClient = null;
        IAudioCaptureClient? captureClient = null;
        var mixFormatPtr = IntPtr.Zero;

        try
        {
            var type = Type.GetTypeFromCLSID(ClsidMmDeviceEnumerator);
            if (type is null) return;
            enumerator = (IMMDeviceEnumerator?)Activator.CreateInstance(type);
            if (enumerator is null) return;

            if (enumerator.GetDefaultAudioEndpoint(EDataFlow.Render, ERole.Console, out device) != 0 || device is null)
            {
                return;
            }

            var iidClient = IidAudioClient;
            if (device.Activate(ref iidClient, 23 /* CLSCTX_ALL */, IntPtr.Zero, out var clientObj) != 0)
            {
                return;
            }
            audioClient = (IAudioClient)clientObj;

            if (audioClient.GetMixFormat(out mixFormatPtr) != 0 || mixFormatPtr == IntPtr.Zero)
            {
                return;
            }

            var fmt = ReadWaveFormat(mixFormatPtr);
            if (fmt.SampleRate <= 0 || fmt.Channels <= 0 || fmt.BlockAlign <= 0)
            {
                return;
            }

            // 100 ms buffer in 100-nanosecond units
            const long bufferDuration = 1_000_000;
            var initHr = audioClient.Initialize(
                0, // AUDCLNT_SHAREMODE_SHARED
                AudClntStreamFlagsLoopback,
                bufferDuration,
                0,
                mixFormatPtr,
                Guid.Empty);
            if (initHr != 0)
            {
                return;
            }

            var iidCapture = IidAudioCaptureClient;
            if (audioClient.GetService(ref iidCapture, out var captureObj) != 0)
            {
                return;
            }
            captureClient = (IAudioCaptureClient)captureObj;

            if (audioClient.Start() != 0)
            {
                return;
            }

            var outChannels = Math.Min(fmt.Channels, 2);
            while (!token.IsCancellationRequested)
            {
                Thread.Sleep(15);
                if (captureClient.GetNextPacketSize(out var packetFrames) != 0)
                {
                    break;
                }

                while (packetFrames > 0 && !token.IsCancellationRequested)
                {
                    var hr = captureClient.GetBuffer(
                        out var dataPtr,
                        out var numFrames,
                        out var flags,
                        out _,
                        out _);
                    if (hr != 0)
                    {
                        break;
                    }

                    try
                    {
                        if (numFrames > 0 && (flags & AudClntBufferFlagsSilent) == 0 && dataPtr != IntPtr.Zero)
                        {
                            var byteCount = checked((int)numFrames * fmt.BlockAlign);
                            var raw = new byte[byteCount];
                            Marshal.Copy(dataPtr, raw, 0, byteCount);
                            var pcm16 = ConvertToPcm16(raw, (int)numFrames, fmt, outChannels);
                            if (pcm16.Length > 0)
                            {
                                onPcmChunk(fmt.SampleRate, outChannels, pcm16);
                            }
                        }
                    }
                    finally
                    {
                        captureClient.ReleaseBuffer(numFrames);
                    }

                    if (captureClient.GetNextPacketSize(out packetFrames) != 0)
                    {
                        break;
                    }
                }
            }

            try { audioClient.Stop(); } catch { }
        }
        catch
        {
            // Audio endpoint unavailable or disconnected; fail safely without affecting desktop session.
        }
        finally
        {
            if (mixFormatPtr != IntPtr.Zero) Marshal.FreeCoTaskMem(mixFormatPtr);
            if (captureClient is not null) Marshal.ReleaseComObject(captureClient);
            if (audioClient is not null) Marshal.ReleaseComObject(audioClient);
            if (device is not null) Marshal.ReleaseComObject(device);
            if (enumerator is not null) Marshal.ReleaseComObject(enumerator);
        }
    }

    private sealed record MixFormatInfo(
        int SampleRate,
        int Channels,
        int BitsPerSample,
        int BlockAlign,
        bool IsFloat);

    private static MixFormatInfo ReadWaveFormat(IntPtr ptr)
    {
        var wFormatTag = (ushort)Marshal.ReadInt16(ptr, 0);
        var channels = Marshal.ReadInt16(ptr, 2);
        var sampleRate = Marshal.ReadInt32(ptr, 4);
        var blockAlign = Marshal.ReadInt16(ptr, 12);
        var bitsPerSample = Marshal.ReadInt16(ptr, 14);
        var isFloat = wFormatTag == WaveFormatIeeeFloat;

        if (wFormatTag == WaveFormatExtensible)
        {
            var cbSize = Marshal.ReadInt16(ptr, 16);
            if (cbSize >= 22)
            {
                var subFormatBytes = new byte[16];
                Marshal.Copy(ptr + 24, subFormatBytes, 0, 16);
                var subFormat = new Guid(subFormatBytes);
                isFloat = subFormat == KsDataFormatSubTypeIeeeFloat;
                if (!isFloat && subFormat != KsDataFormatSubTypePcm)
                {
                    isFloat = bitsPerSample == 32;
                }
            }
        }
        else if (wFormatTag != WaveFormatPcm && wFormatTag != WaveFormatIeeeFloat)
        {
            isFloat = bitsPerSample == 32;
        }

        return new MixFormatInfo(sampleRate, channels, bitsPerSample, blockAlign, isFloat);
    }

    private static byte[] ConvertToPcm16(byte[] raw, int frames, MixFormatInfo fmt, int outChannels)
    {
        var dst = new byte[frames * outChannels * 2];
        var bytesPerSample = fmt.BitsPerSample / 8;
        if (bytesPerSample <= 0)
        {
            return Array.Empty<byte>();
        }

        for (var f = 0; f < frames; f++)
        {
            var frameOffset = f * fmt.BlockAlign;
            for (var c = 0; c < outChannels; c++)
            {
                var srcChannel = Math.Min(c, fmt.Channels - 1);
                var sampleOffset = frameOffset + srcChannel * bytesPerSample;
                if (sampleOffset + bytesPerSample > raw.Length)
                {
                    break;
                }

                short sample16;
                if (fmt.IsFloat && bytesPerSample == 4)
                {
                    var fVal = BitConverter.ToSingle(raw, sampleOffset);
                    fVal = Math.Clamp(fVal, -1.0f, 1.0f);
                    sample16 = (short)Math.Round(fVal * short.MaxValue);
                }
                else if (!fmt.IsFloat && bytesPerSample == 2)
                {
                    sample16 = BinaryPrimitives.ReadInt16LittleEndian(raw.AsSpan(sampleOffset, 2));
                }
                else if (!fmt.IsFloat && bytesPerSample == 4)
                {
                    var val32 = BinaryPrimitives.ReadInt32LittleEndian(raw.AsSpan(sampleOffset, 4));
                    sample16 = (short)(val32 >> 16);
                }
                else
                {
                    sample16 = 0;
                }

                var dstOffset = (f * outChannels + c) * 2;
                BinaryPrimitives.WriteInt16LittleEndian(dst.AsSpan(dstOffset, 2), sample16);
            }
        }

        return dst;
    }

    private enum EDataFlow { Render = 0, Capture = 1, All = 2 }
    private enum ERole { Console = 0, Multimedia = 1, Communications = 2 }

    [ComImport, Guid("A95664D2-9614-4F35-A746-DE8DB63617E6"), InterfaceType(ComInterfaceType.InterfaceIsIUnknown)]
    private interface IMMDeviceEnumerator
    {
        int EnumAudioEndpoints(EDataFlow dataFlow, uint dwStateMask, out IntPtr ppDevices);
        int GetDefaultAudioEndpoint(EDataFlow dataFlow, ERole role, out IMMDevice ppEndpoint);
        int GetDevice([MarshalAs(UnmanagedType.LPWStr)] string pwstrId, out IMMDevice ppDevice);
        int RegisterEndpointNotificationCallback(IntPtr pClient);
        int UnregisterEndpointNotificationCallback(IntPtr pClient);
    }

    [ComImport, Guid("D666063F-1587-4E43-81F1-B948E807363F"), InterfaceType(ComInterfaceType.InterfaceIsIUnknown)]
    private interface IMMDevice
    {
        int Activate(ref Guid iid, uint dwClsCtx, IntPtr pActivationParams, [MarshalAs(UnmanagedType.IUnknown)] out object ppInterface);
        int OpenPropertyStore(uint stgmAccess, out IntPtr ppProperties);
        int GetId([MarshalAs(UnmanagedType.LPWStr)] out string ppstrId);
        int GetState(out uint pdwState);
    }

    [ComImport, Guid("1CB9AD4C-DBFA-4c32-B178-C2F568A703B2"), InterfaceType(ComInterfaceType.InterfaceIsIUnknown)]
    private interface IAudioClient
    {
        int Initialize(int shareMode, int streamFlags, long hnsBufferDuration, long hnsPeriodicity, IntPtr pFormat, [MarshalAs(UnmanagedType.LPStruct)] Guid audioSessionGuid);
        int GetBufferSize(out uint pNumBufferFrames);
        int GetStreamLatency(out long phnsLatency);
        int GetCurrentPadding(out uint pNumPaddingFrames);
        int IsFormatSupported(int shareMode, IntPtr pFormat, out IntPtr ppClosestMatch);
        int GetMixFormat(out IntPtr ppDeviceFormat);
        int GetDevicePeriod(out long phnsDefaultDevicePeriod, out long phnsMinimumDevicePeriod);
        int Start();
        int Stop();
        int Reset();
        int SetEventHandle(IntPtr eventHandle);
        int GetService(ref Guid riid, [MarshalAs(UnmanagedType.IUnknown)] out object ppv);
    }

    [ComImport, Guid("C8ADBD64-E71E-48a0-A4DE-185C395CD317"), InterfaceType(ComInterfaceType.InterfaceIsIUnknown)]
    private interface IAudioCaptureClient
    {
        int GetBuffer(out IntPtr ppData, out uint pNumFramesToRead, out int pdwFlags, out ulong pu64DevicePosition, out ulong pu64QpcPosition);
        int ReleaseBuffer(uint numFramesRead);
        int GetNextPacketSize(out uint pNumFramesInNextPacket);
    }
}
