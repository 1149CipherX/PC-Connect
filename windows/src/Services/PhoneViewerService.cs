using System.Buffers.Binary;
using System.Collections.Concurrent;
using System.IO;
using System.Net;
using System.Net.NetworkInformation;
using System.Net.Sockets;
using System.Security.Cryptography;
using System.Text;
using System.Text.Json;
using System.Windows.Media.Imaging;

namespace PcConnect.WindowsHost.Services;

public sealed record PhoneFileEntry(string Name, long SizeBytes)
{
    public string SizeLabel => SizeBytes < 1024
        ? $"{SizeBytes} B"
        : SizeBytes < 1024 * 1024
            ? $"{SizeBytes / 1024.0:0.#} KB"
            : $"{SizeBytes / (1024.0 * 1024.0):0.#} MB";
    public string Display => $"{Name} ({SizeLabel})";
}

public sealed record DiscoveredPhoneItem(
    string PhoneId,
    string DeviceName,
    string IpAddress,
    int Port,
    bool AccessibilityReady,
    bool ScreenCasting,
    int Width,
    int Height,
    bool IsVerified)
{
    public string StatusBadge => IsVerified ? "Verified ✓" : "PIN Needed";
    public string TouchBadge => AccessibilityReady ? "Touch Ready" : "View Only";
    public string Summary => $"{DeviceName} ({IpAddress}:{Port}) · {StatusBadge} · {TouchBadge}";
}

public sealed class SavedPhoneRecord
{
    public string PhoneId { get; set; } = string.Empty;
    public string DeviceName { get; set; } = "Android Phone";
    public string IpAddress { get; set; } = string.Empty;
    public int Port { get; set; } = PhoneViewerService.PhoneTcpPort;
    public string? AuthToken { get; set; }
    public bool AccessibilityReady { get; set; }
    public DateTimeOffset VerifiedAtUtc { get; set; } = DateTimeOffset.UtcNow;
    public DateTimeOffset LastConnectedAtUtc { get; set; } = DateTimeOffset.UtcNow;

    public bool IsVerified => !string.IsNullOrWhiteSpace(AuthToken);
    public string VerificationBadge => IsVerified ? "Verified ✓" : "PIN Needed";
    public string TouchBadge => AccessibilityReady ? "Touch Ready" : "View Only";
    public string Subtitle => $"{IpAddress}:{Port} · {(IsVerified ? "Verified ✓ (1-tap connect)" : "PIN Needed")} · Last: {LastConnectedAtUtc.ToLocalTime():g}";
}

/// <summary>
/// Connects from Windows PC to an Android Phone running PC Connect "Share Phone to PC" (Port 48255 / UDP 48254).
/// </summary>
public sealed class PhoneViewerService : IDisposable
{
    public const int PhoneDiscoveryPort = 48254;
    public const int PhoneTcpPort = 48255;
    private const byte FrameScreen = 0x01;
    private const byte FrameAudioPcm16 = 0x02;
    private const byte FrameFileChunk = 0x03;
    private const byte FrameFileComplete = 0x04;
    private const byte FrameControlJson = 0x10;
    private const long MaxTransferFileBytes = 150L * 1024 * 1024;

    private readonly SemaphoreSlim _writeLock = new(1, 1);
    private readonly WindowsPcmPlayer _audioPlayer = new();
    private readonly ConcurrentDictionary<string, IncomingPhoneDownload> _incomingDownloads = new(StringComparer.Ordinal);
    private readonly string _savedPhonesPath;
    private readonly string _legacyTokenStorePath;
    private readonly List<SavedPhoneRecord> _savedPhones = new();

    private TcpClient? _client;
    private NetworkStream? _stream;
    private CancellationTokenSource? _cts;
    private int _frameCounter;
    private DateTimeOffset _fpsWindowStart = DateTimeOffset.UtcNow;

    public PhoneViewerService()
    {
        var dir = Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData), "PcConnect");
        Directory.CreateDirectory(dir);
        _savedPhonesPath = Path.Combine(dir, "saved_phones.json");
        _legacyTokenStorePath = Path.Combine(dir, "phone_viewer_tokens.json");
        var userProfile = Environment.GetFolderPath(Environment.SpecialFolder.UserProfile);
        PcSaveFolder = Path.Combine(
            string.IsNullOrWhiteSpace(userProfile) ? Environment.GetFolderPath(Environment.SpecialFolder.MyDocuments) : userProfile,
            "Downloads",
            "PC Connect",
            "From Phone");
        LoadSavedPhones();
    }

    public string PcSaveFolder { get; }
    public bool IsConnected { get; private set; }
    public bool AccessibilityReady { get; private set; }
    public bool ActivePhoneVerified { get; private set; }
    public string? ConnectedPhoneId { get; private set; }
    public string? ConnectedPhoneName { get; private set; }
    public int CurrentFps { get; private set; }
    public int? LatencyMs { get; private set; }
    public int? PhoneBatteryPct { get; private set; }
    public bool PhoneIsCharging { get; private set; }
    public bool AudioEnabled { get; set; }

    public IReadOnlyList<SavedPhoneRecord> GetSavedPhones() =>
        _savedPhones.OrderByDescending(p => p.LastConnectedAtUtc).ToList();

    public event Action<BitmapImage, int, int>? FrameReceived;
    public event Action<string, bool>? StatusChanged; // message, isConnected
    public event Action<string>? ClipboardReceived;
    public event Action<int?, int?, bool>? TelemetryUpdated;
    public event Action<string, bool>? ControlStatusUpdated; // reason, accessibilityReady
    public event Action? SavedPhonesChanged;
    public event Action<List<PhoneFileEntry>>? PhoneFilesUpdated;
    public event Action<string, int>? FileTransferProgressChanged;
    public event Action<string, bool>? FileTransferCompleted;

    public async Task<List<DiscoveredPhoneItem>> DiscoverPhonesAsync(CancellationToken cancellationToken = default)
    {
        var found = new Dictionary<string, DiscoveredPhoneItem>(StringComparer.OrdinalIgnoreCase);
        using var udp = new UdpClient(AddressFamily.InterNetwork) { EnableBroadcast = true };
        udp.Client.ReceiveTimeout = 500;

        var probe = Encoding.UTF8.GetBytes("PC_CONNECT_DISCOVER_PHONE_V1");
        foreach (var target in GetBroadcastAddresses())
        {
            try
            {
                await udp.SendAsync(probe, probe.Length, new IPEndPoint(target, PhoneDiscoveryPort)).ConfigureAwait(false);
            }
            catch
            {
            }
        }

        var deadline = DateTimeOffset.UtcNow.AddMilliseconds(1600);
        while (DateTimeOffset.UtcNow < deadline && !cancellationToken.IsCancellationRequested)
        {
            try
            {
                using var waitCts = CancellationTokenSource.CreateLinkedTokenSource(cancellationToken);
                waitCts.CancelAfter(250);
                var result = await udp.ReceiveAsync(waitCts.Token).ConfigureAwait(false);
                var text = Encoding.UTF8.GetString(result.Buffer);
                using var doc = JsonDocument.Parse(text);
                var root = doc.RootElement;
                if (root.TryGetProperty("kind", out var kindEl) && kindEl.GetString() == "PC_CONNECT_PHONE_ADVERT_V1")
                {
                    var ip = root.TryGetProperty("ip", out var ipEl) ? ipEl.GetString() : result.RemoteEndPoint.Address.ToString();
                    ip ??= result.RemoteEndPoint.Address.ToString();
                    var phoneId = root.TryGetProperty("phoneId", out var idEl) ? idEl.GetString() ?? ip : ip;
                    var name = root.TryGetProperty("deviceName", out var nEl) ? nEl.GetString() ?? "Android Phone" : "Android Phone";
                    var port = root.TryGetProperty("port", out var pEl) ? pEl.GetInt32() : PhoneTcpPort;
                    var access = root.TryGetProperty("accessibilityReady", out var aEl) && aEl.GetBoolean();
                    var casting = root.TryGetProperty("screenCasting", out var sEl) && sEl.GetBoolean();
                    var w = root.TryGetProperty("width", out var wEl) ? wEl.GetInt32() : 1080;
                    var h = root.TryGetProperty("height", out var hEl) ? hEl.GetInt32() : 2400;

                    var existing = FindSavedPhone(phoneId, ip);
                    if (existing is not null)
                    {
                        existing.PhoneId = phoneId;
                        existing.DeviceName = name;
                        existing.IpAddress = ip;
                        existing.Port = port;
                        existing.AccessibilityReady = access;
                        SaveSavedPhones();
                    }

                    found[phoneId] = new DiscoveredPhoneItem(
                        PhoneId: phoneId,
                        DeviceName: name,
                        IpAddress: ip,
                        Port: port,
                        AccessibilityReady: access,
                        ScreenCasting: casting,
                        Width: w,
                        Height: h,
                        IsVerified: existing?.IsVerified == true);
                }
            }
            catch
            {
            }
        }

        SavedPhonesChanged?.Invoke();
        return found.Values.ToList();
    }

    public async Task ConnectAsync(string ipAddress, int port, string pin, string? expectedPhoneId = null)
    {
        Disconnect();
        var cleanIp = ipAddress.Trim();
        if (string.IsNullOrWhiteSpace(cleanIp))
        {
            StatusChanged?.Invoke("Enter your Android phone IP or select a phone below.", false);
            return;
        }

        var existing = FindSavedPhone(expectedPhoneId, cleanIp);
        if (string.IsNullOrWhiteSpace(pin) && existing?.IsVerified != true)
        {
            StatusChanged?.Invoke("This phone is unverified — enter the 6-digit PIN shown on Android.", false);
            return;
        }

        var cts = new CancellationTokenSource();
        _cts = cts;
        var token = cts.Token;

        StatusChanged?.Invoke($"Connecting to phone {cleanIp}:{port}…", false);
        try
        {
            var client = new TcpClient { NoDelay = true };
            _client = client;
            await client.ConnectAsync(cleanIp, port, token).ConfigureAwait(false);
            var stream = client.GetStream();
            _stream = stream;

            var reqPayload = JsonSerializer.Serialize(new
            {
                type = "PHONE_CONNECT_REQUEST",
                viewerId = Environment.MachineName,
                viewerName = Environment.MachineName,
                pin = pin.Trim(),
                authToken = existing?.AuthToken ?? string.Empty,
            });
            await WriteTaggedFrameAsync(stream, FrameControlJson, Encoding.UTF8.GetBytes(reqPayload), token).ConfigureAwait(false);

            StatusChanged?.Invoke(
                existing?.IsVerified == true
                    ? "Verifying trusted phone connection…"
                    : "Waiting for Accept approval on your Android phone…",
                false);

            var first = await ReadTaggedFrameAsync(stream, token).ConfigureAwait(false);
            if (first is null || first.Value.Type != FrameControlJson)
            {
                throw new IOException("Phone closed connection before responding.");
            }

            using var respDoc = JsonDocument.Parse(first.Value.Payload);
            var root = respDoc.RootElement;
            if (!root.TryGetProperty("accepted", out var accEl) || !accEl.GetBoolean())
            {
                var reason = root.TryGetProperty("reason", out var rEl) ? rEl.GetString() : "Declined by phone.";
                if (existing is not null && (reason?.Contains("PIN", StringComparison.OrdinalIgnoreCase) == true ||
                                             reason?.Contains("declined", StringComparison.OrdinalIgnoreCase) == true))
                {
                    existing.AuthToken = null;
                    SaveSavedPhones();
                    SavedPhonesChanged?.Invoke();
                }
                throw new InvalidOperationException(reason ?? "Declined by phone.");
            }

            var phoneId = root.TryGetProperty("phoneId", out var pidEl) ? pidEl.GetString() ?? cleanIp : cleanIp;
            var returnedToken = root.TryGetProperty("authToken", out var tokEl) ? tokEl.GetString() : null;
            var verifiedFlag = !string.IsNullOrWhiteSpace(returnedToken) ||
                               (root.TryGetProperty("verified", out var vEl) && vEl.GetBoolean());

            ConnectedPhoneId = phoneId;
            ConnectedPhoneName = root.TryGetProperty("phoneName", out var pnEl) ? pnEl.GetString() ?? "Android Phone" : "Android Phone";
            AccessibilityReady = root.TryGetProperty("accessibilityReady", out var acEl) && acEl.GetBoolean();
            ActivePhoneVerified = verifiedFlag;

            UpsertSavedPhone(phoneId, ConnectedPhoneName, cleanIp, port, returnedToken ?? existing?.AuthToken, AccessibilityReady);

            IsConnected = true;
            _frameCounter = 0;
            _fpsWindowStart = DateTimeOffset.UtcNow;

            var accessLabel = AccessibilityReady ? "Touch Ready" : "View-Only (Enable Accessibility on Phone)";
            var verifyLabel = ActivePhoneVerified ? "Verified ✓" : "Session";
            StatusChanged?.Invoke($"Connected · {ConnectedPhoneName} ({verifyLabel} · {accessLabel})", true);

            _ = Task.Run(() => ReadLoopAsync(stream, token), token);
            _ = Task.Run(() => PingLoopAsync(stream, token), token);
        }
        catch (Exception ex)
        {
            Disconnect($"Connection failed: {ex.Message}");
        }
    }

    public void UnpairSavedPhone(string phoneIdOrIp)
    {
        var match = FindSavedPhone(phoneIdOrIp, phoneIdOrIp);
        if (match is null) return;
        match.AuthToken = null;
        SaveSavedPhones();
        SavedPhonesChanged?.Invoke();
    }

    public void RemoveSavedPhone(string phoneIdOrIp)
    {
        var match = FindSavedPhone(phoneIdOrIp, phoneIdOrIp);
        if (match is null) return;
        _savedPhones.Remove(match);
        SaveSavedPhones();
        SavedPhonesChanged?.Invoke();
    }

    public SavedPhoneRecord? FindSavedPhone(string? phoneId, string? ipAddress) =>
        _savedPhones.FirstOrDefault(p =>
            (!string.IsNullOrWhiteSpace(phoneId) && string.Equals(p.PhoneId, phoneId, StringComparison.OrdinalIgnoreCase)) ||
            (!string.IsNullOrWhiteSpace(ipAddress) && string.Equals(p.IpAddress, ipAddress, StringComparison.OrdinalIgnoreCase)));

    public void SendTap(double nx, double ny) => _ = SendJsonAsync(new { type = "PHONE_TAP", x = nx, y = ny });

    public void SendLongPress(double nx, double ny, long durationMs = 650) =>
        _ = SendJsonAsync(new { type = "PHONE_LONG_PRESS", x = nx, y = ny, durationMs });

    public void SendSwipe(double x1, double y1, double x2, double y2, long durationMs = 240) =>
        _ = SendJsonAsync(new { type = "PHONE_SWIPE", x1, y1, x2, y2, durationMs });

    public void SendScroll(int delta) => _ = SendJsonAsync(new { type = "PHONE_SCROLL", delta });

    public void SendGlobalAction(string action) => _ = SendJsonAsync(new { type = "PHONE_GLOBAL", action });

    public void SendVolume(string direction) => _ = SendJsonAsync(new { type = "PHONE_VOLUME", direction });

    public void SendKey(string key) => _ = SendJsonAsync(new { type = "PHONE_KEY", key });

    public void SendMediaAction(string action) => _ = SendJsonAsync(new { type = "PHONE_MEDIA", action });

    public void SendText(string text)
    {
        if (!string.IsNullOrEmpty(text))
        {
            _ = SendJsonAsync(new { type = "PHONE_TEXT", text });
        }
    }

    public void SendClipboard(string text)
    {
        if (!string.IsNullOrEmpty(text))
        {
            _ = SendJsonAsync(new { type = "PHONE_CLIPBOARD", text });
        }
    }

    public void RequestPhoneClipboard() => _ = SendJsonAsync(new { type = "PHONE_CLIPBOARD_PULL" });

    public void RequestPhoneFiles() => _ = SendJsonAsync(new { type = "PHONE_FILE_LIST_REQUEST" });

    public void PullPhoneFile(string fileName)
    {
        if (string.IsNullOrWhiteSpace(fileName) || !IsConnected) return;
        FileTransferProgressChanged?.Invoke($"Requesting {fileName} from phone…", 0);
        _ = SendJsonAsync(new { type = "PHONE_FILE_PULL_REQUEST", fileName });
    }

    public async Task<(bool Succeeded, string Message)> SendFileToPhoneAsync(string filePath)
    {
        var stream = _stream;
        if (!IsConnected || stream is null)
        {
            return (false, "Connect to your Android phone first.");
        }
        if (!File.Exists(filePath))
        {
            return (false, "Selected file does not exist.");
        }

        var info = new FileInfo(filePath);
        if (info.Length <= 0 || info.Length > MaxTransferFileBytes)
        {
            return (false, "File must be between 1 byte and 150 MB.");
        }

        var fileId = Guid.NewGuid().ToString("N");
        var token = _cts?.Token ?? CancellationToken.None;
        try
        {
            FileTransferProgressChanged?.Invoke($"Sending {info.Name} to phone…", 0);
            await SendJsonAsync(new
            {
                type = "PHONE_FILE_PUSH_OFFER",
                fileId,
                fileName = info.Name,
                fileSize = info.Length,
            }).ConfigureAwait(false);

            using var sha = IncrementalHash.CreateHash(HashAlgorithmName.SHA256);
            await using var fs = new FileStream(filePath, FileMode.Open, FileAccess.Read, FileShare.Read, 64 * 1024, true);
            var buf = new byte[64 * 1024];
            long offset = 0;

            while (!token.IsCancellationRequested && IsConnected)
            {
                var read = await fs.ReadAsync(buf, token).ConfigureAwait(false);
                if (read <= 0) break;
                sha.AppendData(buf, 0, read);
                var payload = Protocol.FrameCodec.BuildFileChunkPayload(fileId, offset, buf.AsSpan(0, read));
                await WriteTaggedFrameAsync(stream, FrameFileChunk, payload, token).ConfigureAwait(false);
                offset += read;
                var pct = (int)Math.Clamp(offset * 100 / info.Length, 0, 100);
                FileTransferProgressChanged?.Invoke($"Sending {info.Name} to phone… {pct}%", pct);
            }

            var shaHex = Convert.ToHexString(sha.GetHashAndReset());
            var donePayload = Protocol.FrameCodec.BuildFileCompletePayload(fileId, shaHex);
            await WriteTaggedFrameAsync(stream, FrameFileComplete, donePayload, token).ConfigureAwait(false);
            return (true, $"Sent {info.Name} ({offset} bytes) — awaiting phone SHA-256 save confirmation.");
        }
        catch (Exception ex)
        {
            FileTransferCompleted?.Invoke($"Failed to send {info.Name}: {ex.Message}", false);
            return (false, ex.Message);
        }
    }

    public void SendStreamPrefs(int maxWidth, int jpegQuality, int targetFps, bool screenEnabled, bool? audioEnabled = null)
    {
        if (audioEnabled.HasValue)
        {
            AudioEnabled = audioEnabled.Value;
            if (!AudioEnabled)
            {
                _audioPlayer.Stop();
            }
        }
        _ = SendJsonAsync(new
        {
            type = "PHONE_PREFS",
            maxWidth,
            jpegQuality,
            targetFps,
            screenEnabled,
            audioEnabled = AudioEnabled,
        });
    }

    public void Disconnect(string? reason = null)
    {
        var stream = _stream;
        if (stream is not null && IsConnected)
        {
            try
            {
                var bytes = Encoding.UTF8.GetBytes("{\"type\":\"DISCONNECT\"}");
                _ = WriteTaggedFrameAsync(stream, FrameControlJson, bytes, CancellationToken.None);
            }
            catch
            {
            }
        }

        IsConnected = false;
        ActivePhoneVerified = false;
        ConnectedPhoneId = null;
        ConnectedPhoneName = null;
        CurrentFps = 0;
        LatencyMs = null;
        PhoneBatteryPct = null;
        PhoneIsCharging = false;
        _audioPlayer.Stop();
        foreach (var kv in _incomingDownloads)
        {
            if (_incomingDownloads.TryRemove(kv.Key, out var dl))
            {
                try { dl.Stream.Dispose(); } catch { }
                try { dl.Sha.Dispose(); } catch { }
                try { if (File.Exists(dl.TempPath)) File.Delete(dl.TempPath); } catch { }
            }
        }
        try { _cts?.Cancel(); } catch { }
        try { _stream?.Dispose(); } catch { }
        try { _client?.Dispose(); } catch { }
        _cts = null;
        _stream = null;
        _client = null;
        StatusChanged?.Invoke(reason ?? "Disconnected", false);
    }

    private async Task ReadLoopAsync(NetworkStream stream, CancellationToken token)
    {
        try
        {
            while (!token.IsCancellationRequested && IsConnected)
            {
                var packet = await ReadTaggedFrameAsync(stream, token).ConfigureAwait(false);
                if (packet is null) break;

                if (packet.Value.Type == FrameScreen)
                {
                    _frameCounter++;
                    var now = DateTimeOffset.UtcNow;
                    var elapsed = (now - _fpsWindowStart).TotalMilliseconds;
                    if (elapsed >= 1000)
                    {
                        CurrentFps = (int)Math.Round(_frameCounter * 1000.0 / elapsed);
                        _frameCounter = 0;
                        _fpsWindowStart = now;
                    }

                    using var ms = new MemoryStream(packet.Value.Payload, writable: false);
                    var bmp = new BitmapImage();
                    bmp.BeginInit();
                    bmp.CacheOption = BitmapCacheOption.OnLoad;
                    bmp.StreamSource = ms;
                    bmp.EndInit();
                    bmp.Freeze();
                    FrameReceived?.Invoke(bmp, CurrentFps, bmp.PixelWidth);
                }
                else if (packet.Value.Type == FrameAudioPcm16)
                {
                    if (AudioEnabled && packet.Value.Payload.Length > 8)
                    {
                        var sampleRate = BinaryPrimitives.ReadInt32BigEndian(packet.Value.Payload.AsSpan(0, 4));
                        var channels = BinaryPrimitives.ReadInt16BigEndian(packet.Value.Payload.AsSpan(4, 2));
                        var bits = BinaryPrimitives.ReadInt16BigEndian(packet.Value.Payload.AsSpan(6, 2));
                        var pcm = new byte[packet.Value.Payload.Length - 8];
                        Buffer.BlockCopy(packet.Value.Payload, 8, pcm, 0, pcm.Length);
                        _audioPlayer.PlayChunk(sampleRate, channels, bits, pcm);
                    }
                }
                else if (packet.Value.Type == FrameFileChunk)
                {
                    if (Protocol.FrameCodec.TryParseFileChunk(packet.Value.Payload, out var fileId, out _, out var data) &&
                        _incomingDownloads.TryGetValue(fileId, out var dl))
                    {
                        await dl.Stream.WriteAsync(data, token).ConfigureAwait(false);
                        dl.Sha.AppendData(data.Span);
                        dl.ReceivedBytes += data.Length;
                        var pct = dl.TotalBytes > 0 ? (int)Math.Clamp(dl.ReceivedBytes * 100 / dl.TotalBytes, 0, 100) : 0;
                        FileTransferProgressChanged?.Invoke($"Saving {dl.FileName} on PC… {pct}%", pct);
                    }
                }
                else if (packet.Value.Type == FrameFileComplete)
                {
                    if (Protocol.FrameCodec.TryParseFileComplete(packet.Value.Payload, out var fileId, out var expectedSha) &&
                        _incomingDownloads.TryRemove(fileId, out var dl))
                    {
                        try
                        {
                            await dl.Stream.FlushAsync(CancellationToken.None).ConfigureAwait(false);
                            dl.Stream.Dispose();
                            var actualSha = Convert.ToHexString(dl.Sha.GetHashAndReset());
                            dl.Sha.Dispose();
                            if (!string.Equals(actualSha, expectedSha, StringComparison.OrdinalIgnoreCase))
                            {
                                try { if (File.Exists(dl.TempPath)) File.Delete(dl.TempPath); } catch { }
                                FileTransferCompleted?.Invoke($"Checksum mismatch saving {dl.FileName}.", false);
                            }
                            else
                            {
                                Directory.CreateDirectory(PcSaveFolder);
                                var dest = ResolveUniquePcPath(PcSaveFolder, dl.FileName);
                                File.Move(dl.TempPath, dest);
                                FileTransferCompleted?.Invoke($"Saved on PC: {Path.GetFileName(dest)}", true);
                            }
                        }
                        catch (Exception ex)
                        {
                            try { if (File.Exists(dl.TempPath)) File.Delete(dl.TempPath); } catch { }
                            FileTransferCompleted?.Invoke($"Could not save {dl.FileName}: {ex.Message}", false);
                        }
                    }
                }
                else if (packet.Value.Type == FrameControlJson)
                {
                    using var doc = JsonDocument.Parse(packet.Value.Payload);
                    var root = doc.RootElement;
                    var type = root.TryGetProperty("type", out var tEl) ? tEl.GetString() : null;
                    if (type == "PHONE_PONG")
                    {
                        int? rtt = null;
                        if (root.TryGetProperty("ts", out var tsEl))
                        {
                            rtt = (int)Math.Clamp(DateTimeOffset.UtcNow.ToUnixTimeMilliseconds() - tsEl.GetInt64(), 1, 9999);
                            LatencyMs = rtt;
                        }
                        if (root.TryGetProperty("batteryPct", out var bEl))
                        {
                            var bVal = bEl.GetInt32();
                            PhoneBatteryPct = bVal >= 0 ? bVal : null;
                        }
                        PhoneIsCharging = root.TryGetProperty("isCharging", out var chEl) && chEl.GetBoolean();
                        TelemetryUpdated?.Invoke(LatencyMs, PhoneBatteryPct, PhoneIsCharging);
                        if (root.TryGetProperty("accessibilityReady", out var acEl))
                        {
                            var ready = acEl.GetBoolean();
                            if (ready != AccessibilityReady)
                            {
                                AccessibilityReady = ready;
                                var label = ready ? "Touch Ready" : "View-Only (Enable Accessibility on Phone)";
                                StatusChanged?.Invoke($"Connected · {ConnectedPhoneName} (Verified ✓ · {label})", true);
                            }
                        }
                    }
                    else if (type == "PHONE_CONTROL_STATUS")
                    {
                        var ready = root.TryGetProperty("accessibilityReady", out var acEl) && acEl.GetBoolean();
                        var reason = root.TryGetProperty("reason", out var rEl) ? rEl.GetString() ?? string.Empty : string.Empty;
                        AccessibilityReady = ready;
                        ControlStatusUpdated?.Invoke(reason, ready);
                    }
                    else if (type == "PHONE_CLIPBOARD" && root.TryGetProperty("text", out var txtEl))
                    {
                        var text = txtEl.GetString();
                        if (!string.IsNullOrEmpty(text)) ClipboardReceived?.Invoke(text);
                    }
                    else if (type == "PHONE_FILE_LIST_RESPONSE" && root.TryGetProperty("files", out var filesEl))
                    {
                        var entries = new List<PhoneFileEntry>();
                        foreach (var item in filesEl.EnumerateArray())
                        {
                            var name = item.TryGetProperty("name", out var nEl) ? nEl.GetString() : null;
                            var size = item.TryGetProperty("sizeBytes", out var sEl) ? sEl.GetInt64() : 0L;
                            if (!string.IsNullOrWhiteSpace(name))
                            {
                                entries.Add(new PhoneFileEntry(name, size));
                            }
                        }
                        PhoneFilesUpdated?.Invoke(entries);
                    }
                    else if (type == "PHONE_FILE_OFFER")
                    {
                        var fileId = root.TryGetProperty("fileId", out var fidEl) ? fidEl.GetString() : null;
                        var fileName = root.TryGetProperty("fileName", out var fnEl) ? fnEl.GetString() : null;
                        var fileSize = root.TryGetProperty("fileSize", out var fsEl) ? fsEl.GetInt64() : 0L;
                        if (!string.IsNullOrWhiteSpace(fileId) && !string.IsNullOrWhiteSpace(fileName))
                        {
                            var safeName = SanitizeFileName(fileName);
                            var tmp = Path.Combine(Path.GetTempPath(), $"pcconnect_phone_rx_{Guid.NewGuid():N}.part");
                            var fs = new FileStream(tmp, FileMode.Create, FileAccess.Write, FileShare.None, 64 * 1024, true);
                            _incomingDownloads[fileId] = new IncomingPhoneDownload(
                                fileId,
                                safeName,
                                fileSize,
                                tmp,
                                fs,
                                IncrementalHash.CreateHash(HashAlgorithmName.SHA256));
                            FileTransferProgressChanged?.Invoke($"Saving {safeName} on PC… 0%", 0);
                        }
                    }
                    else if (type == "PHONE_FILE_PUSH_ACK")
                    {
                        var fn = root.TryGetProperty("fileName", out var fnEl) ? fnEl.GetString() ?? "file" : "file";
                        var loc = root.TryGetProperty("location", out var lEl) ? lEl.GetString() ?? "Downloads/PC Connect" : "Downloads/PC Connect";
                        FileTransferCompleted?.Invoke($"Saved on phone: {fn} ({loc})", true);
                    }
                    else if (type == "PHONE_FILE_ERROR")
                    {
                        var reason = root.TryGetProperty("reason", out var rEl) ? rEl.GetString() ?? "File transfer failed." : "File transfer failed.";
                        FileTransferCompleted?.Invoke(reason, false);
                    }
                }
            }
        }
        catch
        {
        }
        finally
        {
            if (IsConnected && !token.IsCancellationRequested)
            {
                Disconnect("Phone connection ended.");
            }
        }
    }

    private async Task PingLoopAsync(NetworkStream stream, CancellationToken token)
    {
        try
        {
            while (!token.IsCancellationRequested && IsConnected)
            {
                await Task.Delay(2500, token).ConfigureAwait(false);
                await SendJsonAsync(new { type = "PHONE_PING", ts = DateTimeOffset.UtcNow.ToUnixTimeMilliseconds() }).ConfigureAwait(false);
            }
        }
        catch
        {
        }
    }

    private async Task SendJsonAsync(object obj)
    {
        var stream = _stream;
        if (stream is null || !IsConnected) return;
        try
        {
            var payload = Encoding.UTF8.GetBytes(JsonSerializer.Serialize(obj));
            await WriteTaggedFrameAsync(stream, FrameControlJson, payload, _cts?.Token ?? CancellationToken.None).ConfigureAwait(false);
        }
        catch
        {
        }
    }

    private async Task WriteTaggedFrameAsync(NetworkStream stream, byte frameType, byte[] payload, CancellationToken token)
    {
        var header = new byte[5];
        header[0] = frameType;
        BinaryPrimitives.WriteInt32BigEndian(header.AsSpan(1, 4), payload.Length);
        await _writeLock.WaitAsync(token).ConfigureAwait(false);
        try
        {
            await stream.WriteAsync(header, token).ConfigureAwait(false);
            await stream.WriteAsync(payload, token).ConfigureAwait(false);
            await stream.FlushAsync(token).ConfigureAwait(false);
        }
        finally
        {
            _writeLock.Release();
        }
    }

    private static async Task<(byte Type, byte[] Payload)?> ReadTaggedFrameAsync(NetworkStream stream, CancellationToken token)
    {
        var header = await ReadExactAsync(stream, 5, token).ConfigureAwait(false);
        if (header is null) return null;
        var type = header[0];
        var len = BinaryPrimitives.ReadInt32BigEndian(header.AsSpan(1, 4));
        if (len <= 0 || len > 12 * 1024 * 1024) return null;
        var payload = await ReadExactAsync(stream, len, token).ConfigureAwait(false);
        return payload is null ? null : (type, payload);
    }

    private static async Task<byte[]?> ReadExactAsync(Stream stream, int count, CancellationToken token)
    {
        var buf = new byte[count];
        var offset = 0;
        while (offset < count)
        {
            var read = await stream.ReadAsync(buf.AsMemory(offset, count - offset), token).ConfigureAwait(false);
            if (read <= 0) return null;
            offset += read;
        }
        return buf;
    }

    private static List<IPAddress> GetBroadcastAddresses()
    {
        var list = new List<IPAddress> { IPAddress.Broadcast };
        try
        {
            foreach (var ni in NetworkInterface.GetAllNetworkInterfaces())
            {
                if (ni.OperationalStatus != OperationalStatus.Up || ni.NetworkInterfaceType == NetworkInterfaceType.Loopback) continue;
                foreach (var ua in ni.GetIPProperties().UnicastAddresses)
                {
                    if (ua.Address.AddressFamily != AddressFamily.InterNetwork || ua.IPv4Mask is null) continue;
                    var ip = ua.Address.GetAddressBytes();
                    var mask = ua.IPv4Mask.GetAddressBytes();
                    var bcast = new byte[4];
                    for (var i = 0; i < 4; i++) bcast[i] = (byte)(ip[i] | ~mask[i]);
                    list.Add(new IPAddress(bcast));
                }
            }
        }
        catch
        {
        }
        return list.Distinct().ToList();
    }

    private void UpsertSavedPhone(string phoneId, string name, string ip, int port, string? token, bool accessReady)
    {
        var now = DateTimeOffset.UtcNow;
        var existing = FindSavedPhone(phoneId, ip);
        if (existing is not null)
        {
            existing.PhoneId = phoneId;
            existing.DeviceName = name;
            existing.IpAddress = ip;
            existing.Port = port;
            existing.AuthToken = token;
            existing.AccessibilityReady = accessReady;
            existing.LastConnectedAtUtc = now;
        }
        else
        {
            _savedPhones.Add(new SavedPhoneRecord
            {
                PhoneId = phoneId,
                DeviceName = name,
                IpAddress = ip,
                Port = port,
                AuthToken = token,
                AccessibilityReady = accessReady,
                VerifiedAtUtc = now,
                LastConnectedAtUtc = now,
            });
        }
        SaveSavedPhones();
        SavedPhonesChanged?.Invoke();
    }

    private void LoadSavedPhones()
    {
        _savedPhones.Clear();
        try
        {
            if (File.Exists(_savedPhonesPath))
            {
                var list = JsonSerializer.Deserialize<List<SavedPhoneRecord>>(File.ReadAllText(_savedPhonesPath));
                if (list is not null)
                {
                    _savedPhones.AddRange(list);
                    return;
                }
            }

            if (File.Exists(_legacyTokenStorePath))
            {
                var dict = JsonSerializer.Deserialize<Dictionary<string, string>>(File.ReadAllText(_legacyTokenStorePath));
                if (dict is not null)
                {
                    var now = DateTimeOffset.UtcNow;
                    foreach (var kv in dict)
                    {
                        if (string.IsNullOrWhiteSpace(kv.Value)) continue;
                        _savedPhones.Add(new SavedPhoneRecord
                        {
                            PhoneId = kv.Key,
                            DeviceName = $"Phone ({kv.Key})",
                            IpAddress = kv.Key,
                            Port = PhoneTcpPort,
                            AuthToken = kv.Value,
                            VerifiedAtUtc = now,
                            LastConnectedAtUtc = now,
                        });
                    }
                    SaveSavedPhones();
                }
            }
        }
        catch
        {
        }
    }

    private void SaveSavedPhones()
    {
        try
        {
            File.WriteAllText(_savedPhonesPath, JsonSerializer.Serialize(_savedPhones, new JsonSerializerOptions { WriteIndented = true }));
        }
        catch
        {
        }
    }

    private static string SanitizeFileName(string raw)
    {
        var baseName = Path.GetFileName(raw.Trim());
        var invalid = Path.GetInvalidFileNameChars();
        var cleaned = new string(baseName.Select(c => Array.IndexOf(invalid, c) >= 0 ? '_' : c).ToArray()).Trim();
        return string.IsNullOrWhiteSpace(cleaned) ? $"phone_file_{DateTime.Now:yyyyMMdd_HHmmss}" : cleaned;
    }

    private static string ResolveUniquePcPath(string dir, string fileName)
    {
        var candidate = Path.Combine(dir, fileName);
        if (!File.Exists(candidate)) return candidate;
        var stem = Path.GetFileNameWithoutExtension(fileName);
        var ext = Path.GetExtension(fileName);
        var i = 1;
        while (File.Exists(candidate))
        {
            candidate = Path.Combine(dir, $"{stem} ({i}){ext}");
            i++;
        }
        return candidate;
    }

    public void Dispose()
    {
        Disconnect();
        _audioPlayer.Dispose();
    }

    private sealed class IncomingPhoneDownload
    {
        public IncomingPhoneDownload(
            string fileId,
            string fileName,
            long totalBytes,
            string tempPath,
            FileStream stream,
            IncrementalHash sha)
        {
            FileId = fileId;
            FileName = fileName;
            TotalBytes = totalBytes;
            TempPath = tempPath;
            Stream = stream;
            Sha = sha;
        }

        public string FileId { get; }
        public string FileName { get; }
        public long TotalBytes { get; }
        public string TempPath { get; }
        public FileStream Stream { get; }
        public IncrementalHash Sha { get; }
        public long ReceivedBytes { get; set; }
    }
}
