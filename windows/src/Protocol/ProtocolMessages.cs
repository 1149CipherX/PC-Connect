using System.Buffers.Binary;
using System.IO;
using System.Text;
using System.Text.Json;
using System.Text.Json.Serialization;

namespace PcConnect.WindowsHost.Protocol;

public static class ProtocolConstants
{
    public const int ProtocolVersion = 1;
    public const int DefaultDiscoveryPort = 48250;
    public const int DefaultControlPort = 48251;
    public const int DefaultMediaPort = 48252;
    public const int DefaultNovaSyncPort = 48253;
    public const int MaxControlMessageBytes = 256 * 1024;
    public const int MaxMediaPayloadBytes = 8 * 1024 * 1024;
    public const long MaxTransferFileBytes = 150L * 1024 * 1024;
    public const int FileChunkSizeBytes = 64 * 1024;

    public const byte MediaFrameScreenJpeg = 0x01;
    public const byte MediaFrameAudioPcm16 = 0x02;
    public const byte MediaFrameFileChunk = 0x03;
    public const byte MediaFrameFileComplete = 0x04;
    public const byte RfcommFrameControlJson = 0x10;

    public static readonly JsonSerializerOptions JsonOptions = new()
    {
        PropertyNamingPolicy = JsonNamingPolicy.CamelCase,
        DefaultIgnoreCondition = JsonIgnoreCondition.WhenWritingNull,
    };
}

public sealed record DiscoveryProbe(
    string Type,
    int Version);

public sealed record DiscoveryAnnouncement(
    string Type,
    int Version,
    string HostId,
    string HostName,
    int ControlPort,
    int MediaPort,
    string CertSha256);

public sealed record SharedFileDescriptor(
    string Name,
    long SizeBytes,
    string ModifiedIso);

public sealed record ControlEnvelope(
    string Type,
    string? DeviceId = null,
    string? DeviceName = null,
    string? Pin = null,
    string? AuthToken = null,
    string? SessionId = null,
    string? MediaToken = null,
    string? HostId = null,
    string? HostName = null,
    string? CertSha256 = null,
    int? MediaPort = null,
    bool? Accepted = null,
    string? Reason = null,
    string? Action = null,
    double? X = null,
    double? Y = null,
    int? Button = null,
    int? Delta = null,
    int? KeyCode = null,
    string? Text = null,
    bool? Shift = null,
    bool? Ctrl = null,
    bool? Alt = null,
    bool? Meta = null,
    string? ClipboardText = null,
    bool? ScreenAllowed = null,
    bool? InputAllowed = null,
    bool? ClipboardAllowed = null,
    bool? AudioAllowed = null,
    bool? FileTransferAllowed = null,
    long? Timestamp = null,
    int? MaxWidth = null,
    int? JpegQuality = null,
    int? TargetFps = null,
    bool? ScreenEnabled = null,
    bool? AudioEnabled = null,
    bool? ClipboardEnabled = null,
    string? FileId = null,
    string? FileName = null,
    long? FileSize = null,
    string? FolderName = null,
    IReadOnlyList<SharedFileDescriptor>? Files = null);

public static class FrameCodec
{
    public static async Task WriteJsonFrameAsync(
        Stream stream,
        ControlEnvelope envelope,
        SemaphoreSlim writeLock,
        CancellationToken cancellationToken)
    {
        var jsonBytes = JsonSerializer.SerializeToUtf8Bytes(envelope, ProtocolConstants.JsonOptions);
        if (jsonBytes.Length > ProtocolConstants.MaxControlMessageBytes)
        {
            throw new InvalidOperationException("Control message exceeds maximum size.");
        }

        var packet = new byte[4 + jsonBytes.Length];
        BinaryPrimitives.WriteInt32BigEndian(packet.AsSpan(0, 4), jsonBytes.Length);
        Buffer.BlockCopy(jsonBytes, 0, packet, 4, jsonBytes.Length);

        await writeLock.WaitAsync(cancellationToken).ConfigureAwait(false);
        try
        {
            await stream.WriteAsync(packet, cancellationToken).ConfigureAwait(false);
            await stream.FlushAsync(cancellationToken).ConfigureAwait(false);
        }
        finally
        {
            writeLock.Release();
        }
    }

    public static async Task<ControlEnvelope?> ReadJsonFrameAsync(
        Stream stream,
        CancellationToken cancellationToken)
    {
        var lenBuf = new byte[4];
        if (!await ReadExactlyAsync(stream, lenBuf, cancellationToken).ConfigureAwait(false))
        {
            return null;
        }

        var length = BinaryPrimitives.ReadInt32BigEndian(lenBuf);
        if (length <= 0 || length > ProtocolConstants.MaxControlMessageBytes)
        {
            throw new InvalidDataException($"Invalid control frame length: {length}");
        }

        var payload = new byte[length];
        if (!await ReadExactlyAsync(stream, payload, cancellationToken).ConfigureAwait(false))
        {
            return null;
        }

        return JsonSerializer.Deserialize<ControlEnvelope>(payload, ProtocolConstants.JsonOptions);
    }

    public static async Task WriteTaggedControlFrameAsync(
        Stream stream,
        ControlEnvelope envelope,
        SemaphoreSlim writeLock,
        CancellationToken cancellationToken)
    {
        var jsonBytes = JsonSerializer.SerializeToUtf8Bytes(envelope, ProtocolConstants.JsonOptions);
        await WriteMediaFrameAsync(
            stream,
            ProtocolConstants.RfcommFrameControlJson,
            jsonBytes,
            writeLock,
            cancellationToken).ConfigureAwait(false);
    }

    public static async Task<(byte FrameType, byte[] Payload)?> ReadTaggedFrameAsync(
        Stream stream,
        CancellationToken cancellationToken)
    {
        var header = new byte[5];
        if (!await ReadExactlyAsync(stream, header, cancellationToken).ConfigureAwait(false))
        {
            return null;
        }

        var frameType = header[0];
        var length = BinaryPrimitives.ReadInt32BigEndian(header.AsSpan(1, 4));
        if (length <= 0 || length > ProtocolConstants.MaxMediaPayloadBytes)
        {
            throw new InvalidDataException($"Invalid tagged frame length: {length}");
        }

        var payload = new byte[length];
        if (!await ReadExactlyAsync(stream, payload, cancellationToken).ConfigureAwait(false))
        {
            return null;
        }

        return (frameType, payload);
    }

    public static async Task WriteMediaFrameAsync(
        Stream stream,
        byte frameType,
        ReadOnlyMemory<byte> payload,
        SemaphoreSlim writeLock,
        CancellationToken cancellationToken)
    {
        if (payload.Length <= 0 || payload.Length > ProtocolConstants.MaxMediaPayloadBytes)
        {
            throw new InvalidOperationException("Media payload exceeds bounds.");
        }

        var header = new byte[5];
        header[0] = frameType;
        BinaryPrimitives.WriteInt32BigEndian(header.AsSpan(1, 4), payload.Length);

        await writeLock.WaitAsync(cancellationToken).ConfigureAwait(false);
        try
        {
            await stream.WriteAsync(header, cancellationToken).ConfigureAwait(false);
            await stream.WriteAsync(payload, cancellationToken).ConfigureAwait(false);
            await stream.FlushAsync(cancellationToken).ConfigureAwait(false);
        }
        finally
        {
            writeLock.Release();
        }
    }

    public static byte[] BuildScreenPayload(int width, int height, byte[] jpegBytes)
    {
        var buffer = new byte[8 + jpegBytes.Length];
        BinaryPrimitives.WriteInt32BigEndian(buffer.AsSpan(0, 4), width);
        BinaryPrimitives.WriteInt32BigEndian(buffer.AsSpan(4, 4), height);
        Buffer.BlockCopy(jpegBytes, 0, buffer, 8, jpegBytes.Length);
        return buffer;
    }

    public static byte[] BuildAudioPayload(int sampleRate, int channels, int bitsPerSample, ReadOnlySpan<byte> pcmBytes)
    {
        var buffer = new byte[8 + pcmBytes.Length];
        BinaryPrimitives.WriteInt32BigEndian(buffer.AsSpan(0, 4), sampleRate);
        BinaryPrimitives.WriteInt16BigEndian(buffer.AsSpan(4, 2), (short)channels);
        BinaryPrimitives.WriteInt16BigEndian(buffer.AsSpan(6, 2), (short)bitsPerSample);
        pcmBytes.CopyTo(buffer.AsSpan(8));
        return buffer;
    }

    public static byte[] BuildFileChunkPayload(string fileId, long offset, ReadOnlySpan<byte> data)
    {
        var idBytes = Encoding.UTF8.GetBytes(fileId);
        var buffer = new byte[4 + idBytes.Length + 8 + data.Length];
        BinaryPrimitives.WriteInt32BigEndian(buffer.AsSpan(0, 4), idBytes.Length);
        idBytes.CopyTo(buffer.AsSpan(4));
        BinaryPrimitives.WriteInt64BigEndian(buffer.AsSpan(4 + idBytes.Length, 8), offset);
        data.CopyTo(buffer.AsSpan(4 + idBytes.Length + 8));
        return buffer;
    }

    public static byte[] BuildFileCompletePayload(string fileId, string sha256Hex)
    {
        var idBytes = Encoding.UTF8.GetBytes(fileId);
        var shaBytes = Encoding.ASCII.GetBytes(sha256Hex);
        var buffer = new byte[4 + idBytes.Length + shaBytes.Length];
        BinaryPrimitives.WriteInt32BigEndian(buffer.AsSpan(0, 4), idBytes.Length);
        idBytes.CopyTo(buffer.AsSpan(4));
        shaBytes.CopyTo(buffer.AsSpan(4 + idBytes.Length));
        return buffer;
    }

    public static bool TryParseFileChunk(
        byte[] payload,
        out string fileId,
        out long offset,
        out ReadOnlyMemory<byte> data)
    {
        fileId = string.Empty;
        offset = 0;
        data = ReadOnlyMemory<byte>.Empty;
        if (payload.Length < 12) return false;
        var idLen = BinaryPrimitives.ReadInt32BigEndian(payload.AsSpan(0, 4));
        if (idLen <= 0 || idLen > 256 || payload.Length < 4 + idLen + 8) return false;
        fileId = Encoding.UTF8.GetString(payload, 4, idLen);
        offset = BinaryPrimitives.ReadInt64BigEndian(payload.AsSpan(4 + idLen, 8));
        data = payload.AsMemory(4 + idLen + 8);
        return true;
    }

    public static bool TryParseFileComplete(
        byte[] payload,
        out string fileId,
        out string sha256Hex)
    {
        fileId = string.Empty;
        sha256Hex = string.Empty;
        if (payload.Length < 5) return false;
        var idLen = BinaryPrimitives.ReadInt32BigEndian(payload.AsSpan(0, 4));
        if (idLen <= 0 || idLen > 256 || payload.Length < 4 + idLen) return false;
        fileId = Encoding.UTF8.GetString(payload, 4, idLen);
        sha256Hex = Encoding.ASCII.GetString(payload, 4 + idLen, payload.Length - (4 + idLen)).Trim();
        return sha256Hex.Length > 0;
    }

    private static async Task<bool> ReadExactlyAsync(
        Stream stream,
        byte[] buffer,
        CancellationToken cancellationToken)
    {
        var offset = 0;
        while (offset < buffer.Length)
        {
            var read = await stream.ReadAsync(
                buffer.AsMemory(offset, buffer.Length - offset),
                cancellationToken).ConfigureAwait(false);
            if (read == 0)
            {
                return false;
            }
            offset += read;
        }
        return true;
    }
}
