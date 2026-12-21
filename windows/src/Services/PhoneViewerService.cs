using System.Buffers.Binary;
using System.IO;
using System.Net;
using System.Net.NetworkInformation;
using System.Net.Sockets;
using System.Text;
using System.Text.Json;
using System.Windows.Media.Imaging;

namespace PcConnect.WindowsHost.Services;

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
    private const byte FrameControlJson = 0x10;

    private readonly SemaphoreSlim _writeLock = new(1, 1);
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
        LoadSavedPhones();
    }

    public bool IsConnected { get; private set; }
    public bool AccessibilityReady { get; private set; }
    public bool ActivePhoneVerified { get; private set; }
    public string? ConnectedPhoneId { get; private set; }
    public string? ConnectedPhoneName { get; private set; }
    public int CurrentFps { get; private set; }
    public int? LatencyMs { get; private set; }

    public IReadOnlyList<SavedPhoneRecord> GetSavedPhones() =>
        _savedPhones.OrderByDescending(p => p.LastConnectedAtUtc).ToList();

    public event Action<BitmapImage, int, int>? FrameReceived;
    public event Action<string, bool>? StatusChanged; // message, isConnected
    public event Action<string>? ClipboardReceived;
    public event Action<int?>? TelemetryUpdated;
    public event Action<string, bool>? ControlStatusUpdated; // reason, accessibilityReady
    public event Action? SavedPhonesChanged;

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

    public void SendStreamPrefs(int maxWidth, int jpegQuality, int targetFps, bool screenEnabled) =>
        _ = SendJsonAsync(new { type = "PHONE_PREFS", maxWidth, jpegQuality, targetFps, screenEnabled });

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
                else if (packet.Value.Type == FrameControlJson)
                {
                    using var doc = JsonDocument.Parse(packet.Value.Payload);
                    var root = doc.RootElement;
                    var type = root.TryGetProperty("type", out var tEl) ? tEl.GetString() : null;
                    if (type == "PHONE_PONG")
                    {
                        if (root.TryGetProperty("ts", out var tsEl))
                        {
                            var rtt = (int)Math.Clamp(DateTimeOffset.UtcNow.ToUnixTimeMilliseconds() - tsEl.GetInt64(), 1, 9999);
                            LatencyMs = rtt;
                            TelemetryUpdated?.Invoke(rtt);
                        }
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

    public void Dispose() => Disconnect();
}
