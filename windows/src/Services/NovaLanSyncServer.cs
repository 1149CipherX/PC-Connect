using System.Globalization;
using System.IO;
using System.Net;
using System.Net.Sockets;
using System.Security.Cryptography;
using System.Text;
using System.Text.Json;
using System.Web;

namespace PcConnect.WindowsHost.Services;

/// <summary>
/// Lightweight LAN HTTP bridge (port 48253) letting NOVA on Android over the same Wi-Fi
/// ping PC Connect with the active pairing PIN, list shared/received files, pull backups/files,
/// and push verified NOVA backups into the PC Connect "Received from Phone" folder.
/// Uses raw TcpListener so no Windows URL-ACL / admin registration is required.
/// </summary>
public sealed class NovaLanSyncServer : IDisposable
{
    private const int MaxHeaderBytes = 16 * 1024;
    private const int MaxBodyBytes = 16 * 1024 * 1024;
    private const int MaxDownloadBytes = 16 * 1024 * 1024;

    private readonly int _port;
    private readonly Func<string> _getPin;
    private readonly Func<string> _getHostName;
    private readonly Func<string> _getSharedFolder;
    private readonly Func<string> _getReceivedFolder;
    private readonly Action<string, string>? _onFileSaved;
    private readonly Action<string>? _log;

    private TcpListener? _listener;
    private CancellationTokenSource? _cts;

    public NovaLanSyncServer(
        int port,
        Func<string> getPin,
        Func<string> getHostName,
        Func<string> getSharedFolder,
        Func<string> getReceivedFolder,
        Action<string, string>? onFileSaved = null,
        Action<string>? log = null)
    {
        _port = port;
        _getPin = getPin;
        _getHostName = getHostName;
        _getSharedFolder = getSharedFolder;
        _getReceivedFolder = getReceivedFolder;
        _onFileSaved = onFileSaved;
        _log = log;
    }

    public void Start()
    {
        if (_listener is not null) return;
        _cts = new CancellationTokenSource();
        var listener = new TcpListener(IPAddress.Any, _port);
        listener.Server.SetSocketOption(SocketOptionLevel.Socket, SocketOptionName.ReuseAddress, true);
        listener.Start();
        _listener = listener;
        var token = _cts.Token;
        _ = Task.Run(() => AcceptLoopAsync(listener, token), token);
        _log?.Invoke($"NOVA Wi-Fi sync HTTP bridge listening on port {_port}");
    }

    public void Stop()
    {
        try { _cts?.Cancel(); } catch { }
        try { _listener?.Stop(); } catch { }
        try { _cts?.Dispose(); } catch { }
        _listener = null;
        _cts = null;
    }

    public void Dispose() => Stop();

    private async Task AcceptLoopAsync(TcpListener listener, CancellationToken ct)
    {
        while (!ct.IsCancellationRequested)
        {
            TcpClient? client = null;
            try
            {
                client = await listener.AcceptTcpClientAsync(ct);
                _ = HandleClientAsync(client, ct);
            }
            catch (OperationCanceledException) { break; }
            catch (ObjectDisposedException) { break; }
            catch (Exception ex)
            {
                try { client?.Dispose(); } catch { }
                _log?.Invoke($"NOVA sync accept warning: {ex.Message}");
            }
        }
    }

    private async Task HandleClientAsync(TcpClient client, CancellationToken hostCt)
    {
        using var _ = client;
        client.ReceiveTimeout = 15000;
        client.SendTimeout = 15000;

        using var connCts = CancellationTokenSource.CreateLinkedTokenSource(hostCt);
        connCts.CancelAfter(TimeSpan.FromSeconds(25));
        var ct = connCts.Token;

        try
        {
            var stream = client.GetStream();
            var headerBuf = new byte[MaxHeaderBytes];
            int totalRead = 0;
            int headerEndIndex = -1;

            while (totalRead < MaxHeaderBytes)
            {
                int n = await stream.ReadAsync(headerBuf.AsMemory(totalRead, MaxHeaderBytes - totalRead), ct);
                if (n <= 0) return;
                totalRead += n;
                headerEndIndex = FindHeaderTerminator(headerBuf, totalRead);
                if (headerEndIndex >= 0) break;
            }

            if (headerEndIndex < 0)
            {
                await WriteJsonResponseAsync(stream, 431, "Request Header Fields Too Large",
                    new { ok = false, error = "Headers too large" }, ct);
                return;
            }

            var headerText = Encoding.ASCII.GetString(headerBuf, 0, headerEndIndex);
            var lines = headerText.Split("\r\n", StringSplitOptions.RemoveEmptyEntries);
            if (lines.Length == 0) return;

            var parts = lines[0].Split(' ');
            if (parts.Length < 2)
            {
                await WriteJsonResponseAsync(stream, 400, "Bad Request", new { ok = false, error = "Invalid request line" }, ct);
                return;
            }

            var method = parts[0].Trim().ToUpperInvariant();
            var rawTarget = parts[1].Trim();

            if (method == "OPTIONS")
            {
                await WriteEmptyCorsAsync(stream, ct);
                return;
            }

            var headers = new Dictionary<string, string>(StringComparer.OrdinalIgnoreCase);
            for (int i = 1; i < lines.Length; i++)
            {
                int colon = lines[i].IndexOf(':');
                if (colon > 0)
                {
                    var key = lines[i][..colon].Trim();
                    var val = lines[i][(colon + 1)..].Trim();
                    headers[key] = val;
                }
            }

            // Require PIN match using constant-time byte comparison
            headers.TryGetValue("X-Nova-Pin", out var suppliedPin);
            var expectedPin = _getPin() ?? string.Empty;
            if (string.IsNullOrWhiteSpace(suppliedPin) || !PinEquals(suppliedPin.Trim(), expectedPin.Trim()))
            {
                await WriteJsonResponseAsync(stream, 401, "Unauthorized",
                    new { ok = false, error = "Invalid or missing X-Nova-Pin matching PC Connect PIN." }, ct);
                return;
            }

            var qIdx = rawTarget.IndexOf('?');
            var path = qIdx >= 0 ? rawTarget[..qIdx] : rawTarget;
            var queryString = qIdx >= 0 ? rawTarget[(qIdx + 1)..] : string.Empty;
            var query = HttpUtility.ParseQueryString(queryString);

            if (method == "GET" && path == "/nova/ping")
            {
                var files = EnumerateFiles();
                await WriteJsonResponseAsync(stream, 200, "OK", new
                {
                    ok = true,
                    app = "PC Connect",
                    novaBridge = "1.0",
                    hostName = _getHostName(),
                    sharedFolder = _getSharedFolder(),
                    receivedFolder = _getReceivedFolder(),
                    fileCount = files.Count,
                }, ct);
                return;
            }

            if (method == "GET" && path == "/nova/files")
            {
                var files = EnumerateFiles();
                await WriteJsonResponseAsync(stream, 200, "OK", new { ok = true, files }, ct);
                return;
            }

            if (method == "GET" && path == "/nova/file")
            {
                var name = query["name"] ?? string.Empty;
                var scope = (query["scope"] ?? "received").Trim().ToLowerInvariant();
                var resolved = ResolveSafeFilePath(name, scope);
                if (resolved is null || !File.Exists(resolved))
                {
                    await WriteJsonResponseAsync(stream, 404, "Not Found",
                        new { ok = false, error = "Requested file not found in PC Connect shared/received folder." }, ct);
                    return;
                }

                var fi = new FileInfo(resolved);
                if (fi.Length > MaxDownloadBytes)
                {
                    await WriteJsonResponseAsync(stream, 413, "Payload Too Large",
                        new { ok = false, error = "File exceeds 16 MB LAN pull cap; transfer via main PC Connect app." }, ct);
                    return;
                }

                var bytes = await File.ReadAllBytesAsync(resolved, ct);
                var ctype = resolved.EndsWith(".json", StringComparison.OrdinalIgnoreCase) || resolved.EndsWith(".nova", StringComparison.OrdinalIgnoreCase)
                    ? "application/json; charset=utf-8"
                    : "application/octet-stream";
                await WriteBinaryResponseAsync(stream, 200, "OK", ctype, bytes, ct);
                return;
            }

            if (method == "POST" && path == "/nova/backup")
            {
                int contentLength = 0;
                if (headers.TryGetValue("Content-Length", out var lenStr) &&
                    !int.TryParse(lenStr, NumberStyles.Integer, CultureInfo.InvariantCulture, out contentLength))
                {
                    await WriteJsonResponseAsync(stream, 400, "Bad Request", new { ok = false, error = "Invalid Content-Length" }, ct);
                    return;
                }
                if (contentLength <= 0 || contentLength > MaxBodyBytes)
                {
                    await WriteJsonResponseAsync(stream, 413, "Payload Too Large",
                        new { ok = false, error = "Backup body must be between 1 byte and 16 MB." }, ct);
                    return;
                }

                var bodyBytes = new byte[contentLength];
                int bodyStart = headerEndIndex + 4;
                int alreadyInHeaderBuf = Math.Min(contentLength, Math.Max(0, totalRead - bodyStart));
                if (alreadyInHeaderBuf > 0)
                {
                    Buffer.BlockCopy(headerBuf, bodyStart, bodyBytes, 0, alreadyInHeaderBuf);
                }

                int offset = alreadyInHeaderBuf;
                while (offset < contentLength)
                {
                    int n = await stream.ReadAsync(bodyBytes.AsMemory(offset, contentLength - offset), ct);
                    if (n <= 0)
                    {
                        await WriteJsonResponseAsync(stream, 400, "Bad Request", new { ok = false, error = "Unexpected EOF reading backup" }, ct);
                        return;
                    }
                    offset += n;
                }

                // Sanity-check that uploaded payload is valid JSON before saving as NOVA backup
                using (JsonDocument.Parse(bodyBytes)) { }

                var receivedDir = _getReceivedFolder();
                Directory.CreateDirectory(receivedDir);
                var safeName = SanitizeBackupFileName(query["name"]);
                var overwrite = string.Equals(query["overwrite"], "1", StringComparison.Ordinal) ||
                                string.Equals(query["overwrite"], "true", StringComparison.OrdinalIgnoreCase);

                var targetPath = overwrite
                    ? Path.Combine(receivedDir, safeName)
                    : ResolveUniquePath(receivedDir, safeName);

                await File.WriteAllBytesAsync(targetPath, bodyBytes, ct);
                var savedName = Path.GetFileName(targetPath);
                _onFileSaved?.Invoke(savedName, targetPath);
                _log?.Invoke($"NOVA Wi-Fi backup saved: {savedName} ({bodyBytes.Length} bytes)");

                await WriteJsonResponseAsync(stream, 200, "OK", new
                {
                    ok = true,
                    savedName,
                    bytes = bodyBytes.Length,
                    folder = receivedDir,
                }, ct);
                return;
            }

            await WriteJsonResponseAsync(stream, 404, "Not Found", new { ok = false, error = $"Unknown endpoint {path}" }, ct);
        }
        catch (JsonException)
        {
            try
            {
                await WriteJsonResponseAsync(client.GetStream(), 400, "Bad Request",
                    new { ok = false, error = "Invalid JSON backup payload." }, hostCt);
            }
            catch { }
        }
        catch (Exception ex) when (ex is not OperationCanceledException)
        {
            _log?.Invoke($"NOVA sync request error: {ex.Message}");
        }
    }

    private sealed record ListedFile(string name, string scope, long sizeBytes, string modifiedUtc);

    private List<ListedFile> EnumerateFiles()
    {
        var list = new List<ListedFile>();
        TryCollect(_getReceivedFolder(), "received", list);
        TryCollect(_getSharedFolder(), "shared", list);
        return list
            .OrderByDescending(f => f.modifiedUtc, StringComparer.Ordinal)
            .Take(80)
            .ToList();
    }

    private static void TryCollect(string dirPath, string scope, List<ListedFile> output)
    {
        try
        {
            if (string.IsNullOrWhiteSpace(dirPath) || !Directory.Exists(dirPath)) return;
            foreach (var info in new DirectoryInfo(dirPath).GetFiles("*", SearchOption.TopDirectoryOnly))
            {
                if (info.Attributes.HasFlag(FileAttributes.Hidden) || info.Attributes.HasFlag(FileAttributes.System)) continue;
                output.Add(new ListedFile(info.Name, scope, info.Length, info.LastWriteTimeUtc.ToString("O")));
            }
        }
        catch { }
    }

    private string? ResolveSafeFilePath(string rawName, string scope)
    {
        if (string.IsNullOrWhiteSpace(rawName)) return null;
        var cleanName = Path.GetFileName(rawName.Trim());
        if (!string.Equals(cleanName, rawName.Trim(), StringComparison.Ordinal)) return null;
        if (cleanName.Contains("..")) return null;

        var baseDir = scope == "shared" ? _getSharedFolder() : _getReceivedFolder();
        if (string.IsNullOrWhiteSpace(baseDir)) return null;
        var fullRoot = Path.GetFullPath(baseDir).TrimEnd(Path.DirectorySeparatorChar, Path.AltDirectorySeparatorChar) + Path.DirectorySeparatorChar;
        var candidate = Path.GetFullPath(Path.Combine(baseDir, cleanName));
        return candidate.StartsWith(fullRoot, StringComparison.OrdinalIgnoreCase) ? candidate : null;
    }

    private static string SanitizeBackupFileName(string? rawName)
    {
        var fallback = $"nova-phone-backup-{DateTime.UtcNow:yyyy-MM-dd_HHmmss}.json";
        if (string.IsNullOrWhiteSpace(rawName)) return fallback;
        var baseName = Path.GetFileName(rawName.Trim());
        var clean = new string(baseName.Select(ch => char.IsLetterOrDigit(ch) || ch is '.' or '-' or '_' ? ch : '_').ToArray());
        if (clean.Length < 3 || clean.StartsWith('.')) return fallback;
        if (!clean.EndsWith(".json", StringComparison.OrdinalIgnoreCase) && !clean.EndsWith(".nova", StringComparison.OrdinalIgnoreCase))
        {
            clean += ".json";
        }
        return clean;
    }

    private static string ResolveUniquePath(string dir, string fileName)
    {
        var candidate = Path.Combine(dir, fileName);
        if (!File.Exists(candidate)) return candidate;
        var stem = Path.GetFileNameWithoutExtension(fileName);
        var ext = Path.GetExtension(fileName);
        for (int i = 1; i < 1000; i++)
        {
            var next = Path.Combine(dir, $"{stem}-{i}{ext}");
            if (!File.Exists(next)) return next;
        }
        return Path.Combine(dir, $"{stem}-{DateTimeOffset.UtcNow.ToUnixTimeSeconds()}{ext}");
    }

    private static int FindHeaderTerminator(byte[] buf, int count)
    {
        for (int i = 0; i <= count - 4; i++)
        {
            if (buf[i] == '\r' && buf[i + 1] == '\n' && buf[i + 2] == '\r' && buf[i + 3] == '\n')
                return i;
        }
        return -1;
    }

    private static bool PinEquals(string a, string b)
    {
        var ba = Encoding.UTF8.GetBytes(a);
        var bb = Encoding.UTF8.GetBytes(b);
        return ba.Length > 0 && ba.Length == bb.Length && CryptographicOperations.FixedTimeEquals(ba, bb);
    }

    private static async Task WriteEmptyCorsAsync(NetworkStream stream, CancellationToken ct)
    {
        var head = Encoding.ASCII.GetBytes(
            "HTTP/1.1 204 No Content\r\n" +
            "Access-Control-Allow-Origin: *\r\n" +
            "Access-Control-Allow-Methods: GET, POST, OPTIONS\r\n" +
            "Access-Control-Allow-Headers: Content-Type, X-Nova-Pin\r\n" +
            "Connection: close\r\n\r\n");
        await stream.WriteAsync(head, ct);
        await stream.FlushAsync(ct);
    }

    private static Task WriteJsonResponseAsync(NetworkStream stream, int code, string reason, object payload, CancellationToken ct)
    {
        var bytes = JsonSerializer.SerializeToUtf8Bytes(payload);
        return WriteBinaryResponseAsync(stream, code, reason, "application/json; charset=utf-8", bytes, ct);
    }

    private static async Task WriteBinaryResponseAsync(NetworkStream stream, int code, string reason, string contentType, byte[] body, CancellationToken ct)
    {
        var header = Encoding.ASCII.GetBytes(
            $"HTTP/1.1 {code} {reason}\r\n" +
            $"Content-Type: {contentType}\r\n" +
            $"Content-Length: {body.Length}\r\n" +
            "Access-Control-Allow-Origin: *\r\n" +
            "Access-Control-Allow-Methods: GET, POST, OPTIONS\r\n" +
            "Access-Control-Allow-Headers: Content-Type, X-Nova-Pin\r\n" +
            "Cache-Control: no-store\r\n" +
            "Connection: close\r\n\r\n");
        await stream.WriteAsync(header, ct);
        if (body.Length > 0) await stream.WriteAsync(body, ct);
        await stream.FlushAsync(ct);
    }
}
