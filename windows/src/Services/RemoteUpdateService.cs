using System.Diagnostics;
using System.IO;
using System.Net.Http;
using System.Net.Http.Headers;
using System.Reflection;
using System.Text.Json;

namespace PcConnect.WindowsHost.Services;

public sealed record RemoteReleaseInfo(
    string TagName,
    Version ParsedVersion,
    string Notes,
    string HtmlUrl,
    string? WindowsExeAssetUrl,
    long WindowsExeSizeBytes);

/// <summary>
/// Checks GitHub Releases for newer PC-Connect.exe builds, downloads, and swaps the running executable cleanly.
/// </summary>
public sealed class RemoteUpdateService
{
    public const string DefaultRepo = "1149CipherX/PC-Connect";
    private readonly HttpClient _http;

    public RemoteUpdateService()
    {
        _http = new HttpClient { Timeout = TimeSpan.FromSeconds(30) };
        _http.DefaultRequestHeaders.UserAgent.Add(new ProductInfoHeaderValue("PC-Connect", GetCurrentVersionString()));
        _http.DefaultRequestHeaders.Accept.Add(new MediaTypeWithQualityHeaderValue("application/vnd.github+json"));
    }

    public static Version GetCurrentVersion()
    {
        var ver = Assembly.GetExecutingAssembly().GetName().Version;
        return ver is not null ? new Version(ver.Major, Math.Max(0, ver.Minor), Math.Max(0, ver.Build)) : new Version(1, 1, 0);
    }

    public static string GetCurrentVersionString()
    {
        var v = GetCurrentVersion();
        return $"{v.Major}.{v.Minor}.{v.Build}";
    }

    public async Task<(bool IsUpdateAvailable, RemoteReleaseInfo? Release, string Message)> CheckForUpdateAsync(
        string? repoSlug,
        CancellationToken cancellationToken = default)
    {
        var cleanRepo = NormalizeRepoSlug(repoSlug);
        if (cleanRepo is null)
        {
            return (false, null, "Enter a valid GitHub repo (e.g. 1149CipherX/PC-Connect).");
        }

        try
        {
            var url = $"https://api.github.com/repos/{cleanRepo}/releases/latest";
            using var resp = await _http.GetAsync(url, cancellationToken).ConfigureAwait(false);
            if (!resp.IsSuccessStatusCode)
            {
                var status = (int)resp.StatusCode;
                return status == 404
                    ? (false, null, $"No published GitHub releases found yet at {cleanRepo}.")
                    : (false, null, $"Update server returned HTTP {status}.");
            }

            var json = await resp.Content.ReadAsStringAsync(cancellationToken).ConfigureAwait(false);
            using var doc = JsonDocument.Parse(json);
            var root = doc.RootElement;

            var tag = root.TryGetProperty("tag_name", out var tagEl) ? tagEl.GetString() ?? "v0.0.0" : "v0.0.0";
            var parsed = ParseSemanticVersion(tag);
            if (parsed is null)
            {
                return (false, null, $"Latest release tag '{tag}' is not a semantic version.");
            }

            var notes = root.TryGetProperty("body", out var bodyEl) ? bodyEl.GetString() ?? string.Empty : string.Empty;
            var htmlUrl = root.TryGetProperty("html_url", out var htmlEl)
                ? htmlEl.GetString() ?? $"https://github.com/{cleanRepo}/releases"
                : $"https://github.com/{cleanRepo}/releases";

            string? exeUrl = null;
            long exeSize = 0;
            if (root.TryGetProperty("assets", out var assetsEl) && assetsEl.ValueKind == JsonValueKind.Array)
            {
                foreach (var asset in assetsEl.EnumerateArray())
                {
                    var name = asset.TryGetProperty("name", out var nEl) ? nEl.GetString() ?? string.Empty : string.Empty;
                    if (name.EndsWith(".exe", StringComparison.OrdinalIgnoreCase))
                    {
                        exeUrl = asset.TryGetProperty("browser_download_url", out var uEl) ? uEl.GetString() : null;
                        exeSize = asset.TryGetProperty("size", out var sEl) ? sEl.GetInt64() : 0;
                        break;
                    }
                }
            }

            var release = new RemoteReleaseInfo(tag, parsed, notes, htmlUrl, exeUrl, exeSize);
            var current = GetCurrentVersion();
            if (parsed > current)
            {
                return (true, release, $"Update available: {tag} (current v{GetCurrentVersionString()})");
            }

            return (false, release, $"Up to date (v{GetCurrentVersionString()}, latest {tag}).");
        }
        catch (Exception ex)
        {
            return (false, null, $"Update check failed: {ex.Message}");
        }
    }

    public async Task<(bool Ok, string Message)> DownloadAndApplyExeUpdateAsync(
        RemoteReleaseInfo release,
        Action<int>? onProgress = null,
        CancellationToken cancellationToken = default)
    {
        if (string.IsNullOrWhiteSpace(release.WindowsExeAssetUrl))
        {
            return (false, "Latest release has no .exe download asset. Opening release page instead.");
        }

        var currentExe = Environment.ProcessPath;
        if (string.IsNullOrWhiteSpace(currentExe) || !currentExe.EndsWith(".exe", StringComparison.OrdinalIgnoreCase))
        {
            return (false, "Self-update replace only runs from a packaged .exe.");
        }

        var stagingExe = Path.Combine(Path.GetTempPath(), $"PC-Connect-update-{release.TagName.Replace('/', '_')}.exe");
        var batchScript = Path.Combine(Path.GetTempPath(), "pc_connect_self_update.cmd");

        try
        {
            using var resp = await _http.GetAsync(
                release.WindowsExeAssetUrl,
                HttpCompletionOption.ResponseHeadersRead,
                cancellationToken).ConfigureAwait(false);
            resp.EnsureSuccessStatusCode();

            var totalBytes = resp.Content.Headers.ContentLength ?? release.WindowsExeSizeBytes;
            await using (var remoteStream = await resp.Content.ReadAsStreamAsync(cancellationToken).ConfigureAwait(false))
            await using (var localFile = File.Create(stagingExe))
            {
                var buffer = new byte[64 * 1024];
                long readTotal = 0;
                int read;
                while ((read = await remoteStream.ReadAsync(buffer, cancellationToken).ConfigureAwait(false)) > 0)
                {
                    await localFile.WriteAsync(buffer.AsMemory(0, read), cancellationToken).ConfigureAwait(false);
                    readTotal += read;
                    if (totalBytes > 0)
                    {
                        onProgress?.Invoke((int)Math.Clamp(readTotal * 100 / totalBytes, 1, 99));
                    }
                }
            }

            // Basic PE 'MZ' header sanity check before swapping executable
            var magic = new byte[2];
            using (var checkFs = File.OpenRead(stagingExe))
            {
                if (checkFs.Read(magic, 0, 2) < 2 || magic[0] != (byte)'M' || magic[1] != (byte)'Z')
                {
                    File.Delete(stagingExe);
                    return (false, "Downloaded file is not a valid Windows executable.");
                }
            }

            onProgress?.Invoke(100);

            var pid = Environment.ProcessId;
            var cmd = $@"@echo off
setlocal
:waitloop
tasklist /FI ""PID eq {pid}"" | find ""{pid}"" >nul
if not errorlevel 1 (
    timeout /t 1 /nobreak >nul
    goto waitloop
)
copy /Y ""{stagingExe}"" ""{currentExe}"" >nul
if not errorlevel 1 (
    del /Q ""{stagingExe}"" >nul 2>&1
    start """" ""{currentExe}""
)
del /Q ""%~f0"" >nul 2>&1
";
            File.WriteAllText(batchScript, cmd);

            Process.Start(new ProcessStartInfo("cmd.exe", $"/C \"{batchScript}\"")
            {
                CreateNoWindow = true,
                WindowStyle = ProcessWindowStyle.Hidden,
                UseShellExecute = false,
            });

            return (true, $"Update {release.TagName} downloaded! Restarting PC Connect…");
        }
        catch (Exception ex)
        {
            return (false, $"Update download failed: {ex.Message}");
        }
    }

    public static Version? ParseSemanticVersion(string raw)
    {
        var clean = raw.Trim().TrimStart('v', 'V');
        var dashIdx = clean.IndexOf('-');
        if (dashIdx >= 0) clean = clean[..dashIdx];
        var plusIdx = clean.IndexOf('+');
        if (plusIdx >= 0) clean = clean[..plusIdx];
        if (!Version.TryParse(clean, out var parsed)) return null;
        return new Version(
            Math.Max(0, parsed.Major),
            Math.Max(0, parsed.Minor),
            Math.Max(0, parsed.Build));
    }

    public static string? NormalizeRepoSlug(string? input)
    {
        if (string.IsNullOrWhiteSpace(input)) return null;
        var s = input.Trim();
        const string prefix = "https://github.com/";
        if (s.StartsWith(prefix, StringComparison.OrdinalIgnoreCase))
        {
            s = s[prefix.Length..];
        }
        s = s.Trim('/');
        var parts = s.Split('/', StringSplitOptions.RemoveEmptyEntries);
        if (parts.Length < 2) return null;
        return $"{parts[0]}/{parts[1].Replace(".git", string.Empty, StringComparison.OrdinalIgnoreCase)}";
    }
}
