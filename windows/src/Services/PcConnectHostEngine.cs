using System.Collections.Concurrent;
using System.IO;
using System.Net;
using System.Net.NetworkInformation;
using System.Net.Security;
using System.Net.Sockets;
using System.Security.Authentication;
using System.Security.Cryptography;
using System.Text;
using PcConnect.WindowsHost.Protocol;
using PcConnect.WindowsHost.Security;

namespace PcConnect.WindowsHost.Services;

public sealed record PendingAccessRequest(
    string RequestId,
    string Kind,
    string DeviceId,
    string DeviceName,
    string RemoteEndpoint,
    DateTimeOffset RequestedAt);

public sealed record ActiveSessionInfo(
    string SessionId,
    string DeviceId,
    string DeviceName,
    string RemoteEndpoint,
    DateTimeOffset ConnectedAt);

public sealed class HostStateChangedEventArgs : EventArgs
{
    public required bool IsRunning { get; init; }
    public required string Status { get; init; }
    public required string Detail { get; init; }
    public required string PairingPin { get; init; }
    public required string CertFingerprint { get; init; }
    public required IReadOnlyList<string> LocalIpAddresses { get; init; }
    public required IReadOnlyList<PairedDeviceRecord> PairedDevices { get; init; }
    public required IReadOnlyList<PendingAccessRequest> PendingRequests { get; init; }
    public ActiveSessionInfo? ActiveSession { get; init; }
    public string BluetoothStatus { get; init; } = "Bluetooth standby";
}

/// <summary>
/// Full Windows host runtime: UDP LAN discovery, TLS control/media servers, 6-digit pairing + explicit approval,
/// live screen capture, mouse/keyboard SendInput, clipboard sync, and WASAPI loopback audio streaming.
/// </summary>
public sealed class PcConnectHostEngine : IHostRuntimeService, IHostRequestService, IHostTransportService, IDisposable
{
    private readonly HostIdentityStore _identity;
    private readonly WindowsScreenCaptureService _screenCapture;
    private readonly WindowsInputService _inputService;
    private readonly WindowsAudioCaptureService _audioCapture;
    private readonly WindowsClipboardService _clipboardService;
    private readonly object _stateLock = new();
    private readonly ConcurrentDictionary<string, PendingApprovalEntry> _pendingApprovals = new(StringComparer.Ordinal);
    private readonly ConcurrentDictionary<string, IncomingFileUpload> _incomingUploads = new(StringComparer.Ordinal);

    private LanDiscoveryService? _discovery;
    private BluetoothRfcommHostService? _bluetooth;
    private TcpListener? _controlListener;
    private TcpListener? _mediaListener;
    private NovaLanSyncServer? _novaSync;
    private CancellationTokenSource? _hostCts;
    private ActiveSessionRuntime? _activeSession;
    private string _bluetoothStatus = "Bluetooth offline";

    private bool _allowScreen = true;
    private bool _allowInput = true;
    private bool _allowClipboard = true;
    private bool _allowAudio = true;
    private bool _allowFileTransfer = true;
    private bool _autoApprovePairedDevices = true;
    private string _sharedFolderPath = ResolveDefaultSharedFolder();

    private bool _clientScreenEnabled = true;
    private bool _clientAudioEnabled = true;
    private bool _clientClipboardEnabled = true;
    private int _streamMaxWidth = 1440;
    private int _streamJpegQuality = 65;
    private int _streamTargetFps = 16;

    public PcConnectHostEngine(
        HostIdentityStore? identityStore = null,
        int discoveryPort = ProtocolConstants.DefaultDiscoveryPort,
        int controlPort = ProtocolConstants.DefaultControlPort,
        int mediaPort = ProtocolConstants.DefaultMediaPort)
    {
        _identity = identityStore ?? new HostIdentityStore();
        DiscoveryPort = discoveryPort;
        ControlPort = controlPort;
        MediaPort = mediaPort;
        _screenCapture = new WindowsScreenCaptureService();
        _inputService = new WindowsInputService();
        _audioCapture = new WindowsAudioCaptureService();
        _clipboardService = new WindowsClipboardService();
    }

    public event EventHandler<HostStateChangedEventArgs>? StateChanged;
    public event Action<string, string>? FileSavedOnPc;

    public string ReceivedFolderPath => Path.Combine(_sharedFolderPath, "Received from Phone");

    public bool IsRunning { get; private set; }
    public int ControlPort { get; }
    public int MediaPort { get; }
    public int DiscoveryPort { get; }

    public bool AllowScreenCapture
    {
        get => _allowScreen;
        set
        {
            _allowScreen = value;
            _ = NotifyCapabilitiesAsync();
        }
    }

    public bool AllowInputControl
    {
        get => _allowInput;
        set
        {
            _allowInput = value;
            _ = NotifyCapabilitiesAsync();
        }
    }

    public bool AllowClipboardSync
    {
        get => _allowClipboard;
        set
        {
            _allowClipboard = value;
            _ = NotifyCapabilitiesAsync();
        }
    }

    public bool AllowAudioStreaming
    {
        get => _allowAudio;
        set
        {
            _allowAudio = value;
            _ = NotifyCapabilitiesAsync();
        }
    }

    public bool AllowFileTransfer
    {
        get => _allowFileTransfer;
        set
        {
            _allowFileTransfer = value;
            _ = NotifyCapabilitiesAsync();
        }
    }

    public bool AutoApprovePairedDevices
    {
        get => _autoApprovePairedDevices;
        set
        {
            _autoApprovePairedDevices = value;
            RaiseStateChanged();
        }
    }

    public string SharedFolderPath
    {
        get => _sharedFolderPath;
        set
        {
            if (!string.IsNullOrWhiteSpace(value) && Directory.Exists(value))
            {
                _sharedFolderPath = Path.GetFullPath(value);
                RaiseStateChanged();
            }
        }
    }

    public Task<HostRuntimeSnapshot> GetSnapshotAsync(CancellationToken cancellationToken = default)
    {
        cancellationToken.ThrowIfCancellationRequested();
        var running = IsRunning;
        var session = _activeSession;
        var detail = !running
            ? "Host is offline. Click Start host to enable LAN discovery, pairing, and TLS control/media listeners."
            : session is not null
                ? $"Connected to {session.Info.DeviceName} ({session.Info.RemoteEndpoint})."
                : $"Listening on TCP {ControlPort}/{MediaPort} and UDP {DiscoveryPort} for paired or pairing requests.";

        return Task.FromResult(new HostRuntimeSnapshot(
            IsAvailable: running,
            Status: running ? "Online" : "Offline",
            Detail: detail,
            CheckedAt: DateTimeOffset.Now));
    }

    Task<CapabilityStatus> IHostTransportService.GetStatusAsync(CancellationToken cancellationToken)
    {
        cancellationToken.ThrowIfCancellationRequested();
        return Task.FromResult(new CapabilityStatus(
            IsRunning,
            IsRunning ? $"TLS 1.2/1.3 active on :{ControlPort}/:{MediaPort}" : "Stopped"));
    }

    public HostStateChangedEventArgs GetCurrentState()
    {
        lock (_stateLock)
        {
            return new HostStateChangedEventArgs
            {
                IsRunning = IsRunning,
                Status = IsRunning ? "Online" : "Offline",
                Detail = IsRunning
                    ? (_activeSession is not null
                        ? $"Active session with {_activeSession.Info.DeviceName}"
                        : $"Listening on ports {ControlPort} (TLS) / {DiscoveryPort} (LAN)")
                    : "Host is offline. Click Start host to begin.",
                PairingPin = _identity.GetCurrentPin(),
                CertFingerprint = _identity.ShortFingerprint,
                LocalIpAddresses = GetLocalIpv4Addresses(),
                PairedDevices = _identity.GetPairedDevices(),
                PendingRequests = _pendingApprovals.Values.Select(v => v.Request).OrderBy(r => r.RequestedAt).ToList(),
                ActiveSession = _activeSession?.Info,
                BluetoothStatus = _bluetoothStatus,
            };
        }
    }

    public void StartHost()
    {
        lock (_stateLock)
        {
            if (IsRunning) return;

            _hostCts = new CancellationTokenSource();
            var token = _hostCts.Token;
            try
            {
                _controlListener = new TcpListener(IPAddress.Any, ControlPort);
                _controlListener.Start();

                _mediaListener = new TcpListener(IPAddress.Any, MediaPort);
                _mediaListener.Start();

                _discovery = new LanDiscoveryService(
                    DiscoveryPort,
                    ControlPort,
                    MediaPort,
                    _identity.HostId,
                    _identity.HostName,
                    _identity.CertSha256);
                _discovery.Start();

                IsRunning = true;
                _ = Task.Run(() => AcceptControlLoopAsync(token), token);
                _ = Task.Run(() => AcceptMediaLoopAsync(token), token);

                _novaSync = new NovaLanSyncServer(
                    ProtocolConstants.DefaultNovaSyncPort,
                    () => _identity.GetCurrentPin(),
                    () => _identity.HostName,
                    () => _sharedFolderPath,
                    () => ReceivedFolderPath,
                    (name, path) => FileSavedOnPc?.Invoke(name, path),
                    msg => LogMessage?.Invoke(msg));
                _novaSync.Start();

                _bluetooth = new BluetoothRfcommHostService();
                _bluetoothStatus = "Starting Bluetooth RFCOMM…";
                _ = Task.Run(async () =>
                {
                    var (_, status) = await _bluetooth.StartAsync((readStream, writeStream, remoteLabel) =>
                        HandleBluetoothClientAsync(readStream, writeStream, remoteLabel, token)).ConfigureAwait(false);
                    _bluetoothStatus = status;
                    RaiseStateChanged();
                }, token);
            }
            catch
            {
                try { _discovery?.Dispose(); } catch { }
                _discovery = null;
                try { _novaSync?.Stop(); } catch { }
                _novaSync = null;
                try { _controlListener?.Stop(); } catch { }
                try { _mediaListener?.Stop(); } catch { }
                _controlListener = null;
                _mediaListener = null;
                _hostCts.Dispose();
                _hostCts = null;
                IsRunning = false;
                throw;
            }
        }

        RaiseStateChanged();
    }

    public void StopHost()
    {
        lock (_stateLock)
        {
            if (!IsRunning) return;
            IsRunning = false;

            _hostCts?.Cancel();
            try { _discovery?.Stop(); } catch { }
            try { _discovery?.Dispose(); } catch { }
            _discovery = null;

            try { _bluetooth?.Stop(); } catch { }
            try { _bluetooth?.Dispose(); } catch { }
            _bluetooth = null;
            _bluetoothStatus = "Bluetooth offline";

            try { _novaSync?.Stop(); } catch { }
            _novaSync = null;
            try { _controlListener?.Stop(); } catch { }
            try { _mediaListener?.Stop(); } catch { }
            _controlListener = null;
            _mediaListener = null;

            foreach (var entry in _pendingApprovals.Values)
            {
                entry.Completion.TrySetResult(false);
            }
            _pendingApprovals.Clear();

            DisconnectActiveSessionInternal("Host stopped by user.");
            _hostCts?.Dispose();
            _hostCts = null;
        }

        RaiseStateChanged();
    }

    public string RotatePin()
    {
        var pin = _identity.RotatePin();
        RaiseStateChanged();
        return pin;
    }

    public Task<RequestDecisionResult> DecideAsync(
        string requestId,
        RequestDecision decision,
        CancellationToken cancellationToken = default)
    {
        cancellationToken.ThrowIfCancellationRequested();
        if (!_pendingApprovals.TryRemove(requestId, out var entry))
        {
            RaiseStateChanged();
            return Task.FromResult(new RequestDecisionResult(false, "Request expired or already handled."));
        }

        var accepted = decision == RequestDecision.Accept;
        entry.Completion.TrySetResult(accepted);
        RaiseStateChanged();
        return Task.FromResult(new RequestDecisionResult(
            true,
            accepted ? $"Accepted {entry.Request.DeviceName}." : $"Rejected {entry.Request.DeviceName}."));
    }

    public void DisconnectActiveSession(string reason = "Disconnected by Windows host.")
    {
        lock (_stateLock)
        {
            DisconnectActiveSessionInternal(reason);
        }
        RaiseStateChanged();
    }

    public void RevokePairedDevice(string deviceId)
    {
        var revoked = _identity.RevokeDevice(deviceId);
        if (revoked)
        {
            lock (_stateLock)
            {
                if (_activeSession is not null &&
                    string.Equals(_activeSession.Info.DeviceId, deviceId, StringComparison.Ordinal))
                {
                    DisconnectActiveSessionInternal("Device pairing was revoked on the Windows host.");
                }
            }
            RaiseStateChanged();
        }
    }

    public async Task<(bool Succeeded, string Message)> SendFileToPhoneAsync(string filePath)
    {
        var session = _activeSession;
        if (session is null || session.Cts.IsCancellationRequested)
        {
            return (false, "No active session connected.");
        }
        if (!AllowFileTransfer)
        {
            return (false, "File transfer is disabled on the host.");
        }
        if (session.MediaStream is null || session.MediaWriteLock is null)
        {
            return (false, "Media channel is not ready yet.");
        }
        if (!File.Exists(filePath))
        {
            return (false, "Selected file does not exist.");
        }

        var info = new FileInfo(filePath);
        if (info.Length <= 0 || info.Length > ProtocolConstants.MaxTransferFileBytes)
        {
            return (false, "File must be between 1 byte and 150 MB.");
        }

        var fileId = Guid.NewGuid().ToString("N");
        try
        {
            await SendControlEnvelopeAsync(
                session,
                new ControlEnvelope(
                    "FILE_OFFER",
                    FileId: fileId,
                    FileName: info.Name,
                    FileSize: info.Length),
                session.Cts.Token).ConfigureAwait(false);

            _ = Task.Run(() => StreamFileOverMediaAsync(session, fileId, filePath), session.Cts.Token);
            return (true, $"Sending {info.Name} ({FormatBytes(info.Length)}) to phone…");
        }
        catch (Exception ex)
        {
            return (false, $"Failed to send file: {ex.Message}");
        }
    }

    private async Task SendSharedFileListAsync(ActiveSessionRuntime session)
    {
        var files = AllowFileTransfer ? ListSharedFiles() : new List<SharedFileDescriptor>();
        var folderName = Path.GetFileName(_sharedFolderPath);
        if (string.IsNullOrWhiteSpace(folderName)) folderName = _sharedFolderPath;

        await SendControlEnvelopeAsync(
            session,
            new ControlEnvelope(
                "FILE_LIST_RESPONSE",
                FolderName: folderName,
                Files: files,
                FileTransferAllowed: AllowFileTransfer),
            session.Cts.Token).ConfigureAwait(false);
    }

    private async Task HandleFilePullAsync(ActiveSessionRuntime session, string? requestedName)
    {
        if (!AllowFileTransfer)
        {
            await SendControlEnvelopeAsync(
                session,
                new ControlEnvelope("FILE_ERROR", Reason: "File saving is disabled on the Windows host."),
                session.Cts.Token).ConfigureAwait(false);
            return;
        }

        var safePath = ResolveSafeSharedFile(requestedName);
        if (safePath is null)
        {
            await SendControlEnvelopeAsync(
                session,
                new ControlEnvelope("FILE_ERROR", Reason: "Requested file is not available in the shared folder."),
                session.Cts.Token).ConfigureAwait(false);
            return;
        }

        await SendFileToPhoneAsync(safePath).ConfigureAwait(false);
    }

    private async Task StreamFileOverMediaAsync(ActiveSessionRuntime session, string fileId, string filePath)
    {
        var media = session.MediaStream;
        var mediaLock = session.MediaWriteLock;
        if (media is null || mediaLock is null) return;

        var buffer = new byte[ProtocolConstants.FileChunkSizeBytes];
        long offset = 0;

        try
        {
            using var sha = IncrementalHash.CreateHash(HashAlgorithmName.SHA256);
            await using var fs = new FileStream(
                filePath,
                FileMode.Open,
                FileAccess.Read,
                FileShare.Read,
                bufferSize: ProtocolConstants.FileChunkSizeBytes,
                useAsync: true);

            while (!session.Cts.IsCancellationRequested)
            {
                var read = await fs.ReadAsync(buffer, session.Cts.Token).ConfigureAwait(false);
                if (read <= 0) break;

                sha.AppendData(buffer, 0, read);
                var payload = FrameCodec.BuildFileChunkPayload(fileId, offset, buffer.AsSpan(0, read));
                await FrameCodec.WriteMediaFrameAsync(
                    media,
                    ProtocolConstants.MediaFrameFileChunk,
                    payload,
                    mediaLock,
                    session.Cts.Token).ConfigureAwait(false);
                offset += read;
            }

            var shaHex = Convert.ToHexString(sha.GetHashAndReset());
            var donePayload = FrameCodec.BuildFileCompletePayload(fileId, shaHex);
            await FrameCodec.WriteMediaFrameAsync(
                media,
                ProtocolConstants.MediaFrameFileComplete,
                donePayload,
                mediaLock,
                session.Cts.Token).ConfigureAwait(false);
        }
        catch
        {
            // Ignore stream abort if session disconnected mid-transfer.
        }
    }

    private async Task HandleFilePushOfferAsync(ActiveSessionRuntime session, ControlEnvelope msg)
    {
        if (!AllowFileTransfer)
        {
            await SendControlEnvelopeAsync(
                session,
                new ControlEnvelope("FILE_ERROR", FileId: msg.FileId, Reason: "File transfer is disabled on the Windows host."),
                session.Cts.Token).ConfigureAwait(false);
            return;
        }

        var fileId = (msg.FileId ?? string.Empty).Trim();
        var rawName = (msg.FileName ?? string.Empty).Trim();
        var fileSize = msg.FileSize ?? 0L;
        if (string.IsNullOrWhiteSpace(fileId) || string.IsNullOrWhiteSpace(rawName) ||
            fileSize <= 0 || fileSize > ProtocolConstants.MaxTransferFileBytes)
        {
            await SendControlEnvelopeAsync(
                session,
                new ControlEnvelope("FILE_ERROR", FileId: msg.FileId, Reason: "Invalid file offer or size exceeds 150 MB."),
                session.Cts.Token).ConfigureAwait(false);
            return;
        }

        var safeName = SanitizeFileName(rawName);
        var tempPath = Path.Combine(Path.GetTempPath(), $"pcconnect_rx_{Guid.NewGuid():N}.part");
        try
        {
            var fs = new FileStream(tempPath, FileMode.Create, FileAccess.Write, FileShare.None, 64 * 1024, useAsync: true);
            var upload = new IncomingFileUpload(
                fileId,
                safeName,
                fileSize,
                tempPath,
                fs,
                IncrementalHash.CreateHash(HashAlgorithmName.SHA256));
            _incomingUploads[fileId] = upload;
            await SendControlEnvelopeAsync(
                session,
                new ControlEnvelope("FILE_PUSH_ACK", Accepted: true, FileId: fileId, FileName: safeName),
                session.Cts.Token).ConfigureAwait(false);
        }
        catch (Exception ex)
        {
            try { if (File.Exists(tempPath)) File.Delete(tempPath); } catch { }
            await SendControlEnvelopeAsync(
                session,
                new ControlEnvelope("FILE_ERROR", FileId: fileId, Reason: $"Could not open destination file on PC: {ex.Message}"),
                session.Cts.Token).ConfigureAwait(false);
        }
    }

    private async Task ReadMediaFramesFromPhoneAsync(Stream mediaStream, ActiveSessionRuntime session, CancellationToken token)
    {
        try
        {
            while (!token.IsCancellationRequested)
            {
                var frame = await FrameCodec.ReadTaggedFrameAsync(mediaStream, token).ConfigureAwait(false);
                if (frame is null) break;
                await HandleIncomingMediaFrameAsync(session, frame.Value.FrameType, frame.Value.Payload).ConfigureAwait(false);
            }
        }
        catch
        {
            // Media reader stopped on disconnect.
        }
    }

    private async Task HandleIncomingMediaFrameAsync(ActiveSessionRuntime session, byte frameType, byte[] payload)
    {
        if (frameType == ProtocolConstants.MediaFrameFileChunk)
        {
            if (!FrameCodec.TryParseFileChunk(payload, out var fileId, out _, out var data)) return;
            if (!_incomingUploads.TryGetValue(fileId, out var upload)) return;
            await upload.WriteLock.WaitAsync(session.Cts.Token).ConfigureAwait(false);
            try
            {
                await upload.Stream.WriteAsync(data, session.Cts.Token).ConfigureAwait(false);
                upload.Sha.AppendData(data.Span);
                upload.ReceivedBytes += data.Length;
            }
            finally
            {
                upload.WriteLock.Release();
            }
        }
        else if (frameType == ProtocolConstants.MediaFrameFileComplete)
        {
            if (!FrameCodec.TryParseFileComplete(payload, out var fileId, out var expectedSha)) return;
            if (!_incomingUploads.TryRemove(fileId, out var upload)) return;

            await upload.WriteLock.WaitAsync(CancellationToken.None).ConfigureAwait(false);
            string actualSha;
            try
            {
                await upload.Stream.FlushAsync(CancellationToken.None).ConfigureAwait(false);
                upload.Stream.Dispose();
                actualSha = Convert.ToHexString(upload.Sha.GetHashAndReset());
            }
            catch (Exception ex)
            {
                try { if (File.Exists(upload.TempPath)) File.Delete(upload.TempPath); } catch { }
                upload.Dispose();
                await SendControlEnvelopeAsync(
                    session,
                    new ControlEnvelope("FILE_ERROR", FileId: fileId, Reason: $"Save failed for {upload.FileName}: {ex.Message}"),
                    CancellationToken.None).ConfigureAwait(false);
                return;
            }
            finally
            {
                upload.WriteLock.Release();
            }

            try
            {
                if (!string.Equals(actualSha, expectedSha, StringComparison.OrdinalIgnoreCase))
                {
                    if (File.Exists(upload.TempPath)) File.Delete(upload.TempPath);
                    upload.Dispose();
                    await SendControlEnvelopeAsync(
                        session,
                        new ControlEnvelope("FILE_ERROR", FileId: fileId, Reason: $"SHA-256 mismatch while saving {upload.FileName} on PC."),
                        CancellationToken.None).ConfigureAwait(false);
                    return;
                }

                Directory.CreateDirectory(ReceivedFolderPath);
                var finalPath = ResolveUniqueDestination(ReceivedFolderPath, upload.FileName);
                File.Move(upload.TempPath, finalPath);
                var savedName = Path.GetFileName(finalPath);
                upload.Dispose();

                await SendControlEnvelopeAsync(
                    session,
                    new ControlEnvelope(
                        "FILE_PUSH_COMPLETE_ACK",
                        Accepted: true,
                        FileId: fileId,
                        FileName: savedName,
                        FolderName: "Received from Phone"),
                    CancellationToken.None).ConfigureAwait(false);

                FileSavedOnPc?.Invoke(savedName, finalPath);
            }
            catch (Exception ex)
            {
                try { if (File.Exists(upload.TempPath)) File.Delete(upload.TempPath); } catch { }
                upload.Dispose();
                await SendControlEnvelopeAsync(
                    session,
                    new ControlEnvelope("FILE_ERROR", FileId: fileId, Reason: $"Could not move saved file: {ex.Message}"),
                    CancellationToken.None).ConfigureAwait(false);
            }
        }
    }

    private static string SanitizeFileName(string name)
    {
        var baseName = Path.GetFileName(name.Trim());
        var invalid = Path.GetInvalidFileNameChars();
        var cleaned = new string(baseName.Select(c => Array.IndexOf(invalid, c) >= 0 ? '_' : c).ToArray()).Trim();
        return string.IsNullOrWhiteSpace(cleaned) ? $"phone_file_{DateTime.Now:yyyyMMdd_HHmmss}" : cleaned;
    }

    private static string ResolveUniqueDestination(string dir, string fileName)
    {
        var candidate = Path.Combine(dir, fileName);
        if (!File.Exists(candidate)) return candidate;
        var stem = Path.GetFileNameWithoutExtension(fileName);
        var ext = Path.GetExtension(fileName);
        var index = 1;
        while (File.Exists(candidate))
        {
            candidate = Path.Combine(dir, $"{stem} ({index}){ext}");
            index++;
        }
        return candidate;
    }

    private List<SharedFileDescriptor> ListSharedFiles()
    {
        try
        {
            var dir = new DirectoryInfo(_sharedFolderPath);
            if (!dir.Exists) return new List<SharedFileDescriptor>();

            return dir.EnumerateFiles()
                .Where(f => !f.Attributes.HasFlag(FileAttributes.Hidden) &&
                            !f.Attributes.HasFlag(FileAttributes.System) &&
                            f.Length > 0 &&
                            f.Length <= ProtocolConstants.MaxTransferFileBytes)
                .OrderByDescending(f => f.LastWriteTimeUtc)
                .Take(60)
                .Select(f => new SharedFileDescriptor(
                    f.Name,
                    f.Length,
                    f.LastWriteTimeUtc.ToString("O")))
                .ToList();
        }
        catch
        {
            return new List<SharedFileDescriptor>();
        }
    }

    private string? ResolveSafeSharedFile(string? requestedName)
    {
        if (string.IsNullOrWhiteSpace(requestedName)) return null;
        var cleanName = Path.GetFileName(requestedName);
        if (!string.Equals(cleanName, requestedName, StringComparison.Ordinal)) return null;

        var root = Path.GetFullPath(_sharedFolderPath);
        var candidate = Path.GetFullPath(Path.Combine(root, cleanName));
        if (!candidate.StartsWith(root + Path.DirectorySeparatorChar, StringComparison.OrdinalIgnoreCase))
        {
            return null;
        }

        return File.Exists(candidate) ? candidate : null;
    }

    private static string ResolveDefaultSharedFolder()
    {
        var desktop = Environment.GetFolderPath(Environment.SpecialFolder.DesktopDirectory);
        if (!string.IsNullOrWhiteSpace(desktop) && Directory.Exists(desktop)) return desktop;
        var docs = Environment.GetFolderPath(Environment.SpecialFolder.MyDocuments);
        return !string.IsNullOrWhiteSpace(docs) && Directory.Exists(docs) ? docs : AppContext.BaseDirectory;
    }

    private static string FormatBytes(long bytes)
    {
        if (bytes < 1024) return $"{bytes} B";
        if (bytes < 1024 * 1024) return $"{bytes / 1024.0:0.#} KB";
        return $"{bytes / (1024.0 * 1024.0):0.#} MB";
    }

    private async Task AcceptControlLoopAsync(CancellationToken token)
    {
        while (!token.IsCancellationRequested && _controlListener is not null)
        {
            try
            {
                var tcpClient = await _controlListener.AcceptTcpClientAsync(token).ConfigureAwait(false);
                _ = Task.Run(() => HandleControlClientAsync(tcpClient, token), token);
            }
            catch (OperationCanceledException)
            {
                break;
            }
            catch (ObjectDisposedException)
            {
                break;
            }
            catch
            {
                // Keep listener alive on transient accept errors.
            }
        }
    }

    private async Task AcceptMediaLoopAsync(CancellationToken token)
    {
        while (!token.IsCancellationRequested && _mediaListener is not null)
        {
            try
            {
                var tcpClient = await _mediaListener.AcceptTcpClientAsync(token).ConfigureAwait(false);
                _ = Task.Run(() => HandleMediaClientAsync(tcpClient, token), token);
            }
            catch (OperationCanceledException)
            {
                break;
            }
            catch (ObjectDisposedException)
            {
                break;
            }
            catch
            {
                // Keep listener alive on transient accept errors.
            }
        }
    }

    private async Task HandleControlClientAsync(TcpClient tcpClient, CancellationToken hostToken)
    {
        tcpClient.NoDelay = true;
        var remoteIp = (tcpClient.Client.RemoteEndPoint as IPEndPoint)?.Address.ToString() ?? "unknown";
        var writeLock = new SemaphoreSlim(1, 1);

        try
        {
            using (tcpClient)
            await using (var ssl = new SslStream(tcpClient.GetStream(), leaveInnerStreamOpen: false))
            {
                await ssl.AuthenticateAsServerAsync(
                    new SslServerAuthenticationOptions
                    {
                        ServerCertificate = _identity.Certificate,
                        ClientCertificateRequired = false,
                        EnabledSslProtocols = SslProtocols.Tls12 | SslProtocols.Tls13,
                        CertificateRevocationCheckMode = System.Security.Cryptography.X509Certificates.X509RevocationMode.NoCheck,
                    },
                    hostToken).ConfigureAwait(false);

                var first = await FrameCodec.ReadJsonFrameAsync(ssl, hostToken).ConfigureAwait(false);
                if (first is null)
                {
                    return;
                }

                if (string.Equals(first.Type, "PAIR_REQUEST", StringComparison.Ordinal))
                {
                    await HandlePairRequestAsync(ssl, writeLock, first, remoteIp, isBluetooth: false, hostToken).ConfigureAwait(false);
                    return;
                }

                if (string.Equals(first.Type, "SESSION_REQUEST", StringComparison.Ordinal))
                {
                    await HandleSessionClientAsync(ssl, ssl, writeLock, first, remoteIp, isBluetooth: false, hostToken).ConfigureAwait(false);
                }
            }
        }
        catch
        {
            // Client disconnected or TLS handshake failed.
        }
        finally
        {
            writeLock.Dispose();
        }
    }

    private async Task HandleBluetoothClientAsync(
        Stream readStream,
        Stream writeStream,
        string remoteLabel,
        CancellationToken hostToken)
    {
        var writeLock = new SemaphoreSlim(1, 1);
        try
        {
            var firstFrame = await FrameCodec.ReadTaggedFrameAsync(readStream, hostToken).ConfigureAwait(false);
            if (firstFrame is null || firstFrame.Value.FrameType != ProtocolConstants.RfcommFrameControlJson)
            {
                return;
            }

            var first = System.Text.Json.JsonSerializer.Deserialize<ControlEnvelope>(
                firstFrame.Value.Payload,
                ProtocolConstants.JsonOptions);
            if (first is null)
            {
                return;
            }

            if (string.Equals(first.Type, "PAIR_REQUEST", StringComparison.Ordinal))
            {
                await HandlePairRequestAsync(writeStream, writeLock, first, remoteLabel, isBluetooth: true, hostToken)
                    .ConfigureAwait(false);
                return;
            }

            if (string.Equals(first.Type, "SESSION_REQUEST", StringComparison.Ordinal))
            {
                await HandleSessionClientAsync(readStream, writeStream, writeLock, first, remoteLabel, isBluetooth: true, hostToken)
                    .ConfigureAwait(false);
            }
        }
        catch
        {
            // Bluetooth client disconnected.
        }
        finally
        {
            writeLock.Dispose();
        }
    }

    private static Task WriteRawControlAsync(
        Stream writeStream,
        ControlEnvelope envelope,
        SemaphoreSlim writeLock,
        bool isBluetooth,
        CancellationToken cancellationToken)
    {
        return isBluetooth
            ? FrameCodec.WriteTaggedControlFrameAsync(writeStream, envelope, writeLock, cancellationToken)
            : FrameCodec.WriteJsonFrameAsync(writeStream, envelope, writeLock, cancellationToken);
    }

    private static Task SendControlEnvelopeAsync(
        ActiveSessionRuntime session,
        ControlEnvelope envelope,
        CancellationToken cancellationToken)
    {
        return WriteRawControlAsync(
            session.ControlStream,
            envelope,
            session.ControlWriteLock,
            session.IsBluetooth,
            cancellationToken);
    }

    private async Task HandlePairRequestAsync(
        Stream writeStream,
        SemaphoreSlim writeLock,
        ControlEnvelope request,
        string remoteIp,
        bool isBluetooth,
        CancellationToken hostToken)
    {
        var deviceId = (request.DeviceId ?? string.Empty).Trim();
        var deviceName = string.IsNullOrWhiteSpace(request.DeviceName) ? "Android Device" : request.DeviceName.Trim();

        if (string.IsNullOrWhiteSpace(deviceId))
        {
            await WriteRawControlAsync(
                writeStream,
                new ControlEnvelope("PAIR_RESULT", Accepted: false, Reason: "Missing device identifier."),
                writeLock,
                isBluetooth,
                hostToken).ConfigureAwait(false);
            return;
        }

        if (!_identity.TryVerifyPin(remoteIp, request.Pin, out var pinError))
        {
            await WriteRawControlAsync(
                writeStream,
                new ControlEnvelope("PAIR_RESULT", Accepted: false, Reason: pinError),
                writeLock,
                isBluetooth,
                hostToken).ConfigureAwait(false);
            return;
        }

        var approved = await RequestUserApprovalAsync("Pairing", deviceId, deviceName, remoteIp, hostToken)
            .ConfigureAwait(false);
        if (!approved)
        {
            await WriteRawControlAsync(
                writeStream,
                new ControlEnvelope("PAIR_RESULT", Accepted: false, Reason: "Pairing declined or timed out on Windows host."),
                writeLock,
                isBluetooth,
                hostToken).ConfigureAwait(false);
            return;
        }

        var authToken = _identity.RegisterPairedDevice(deviceId, deviceName);
        _identity.RotatePin();
        RaiseStateChanged();

        await WriteRawControlAsync(
            writeStream,
            new ControlEnvelope(
                "PAIR_RESULT",
                Accepted: true,
                AuthToken: authToken,
                HostId: _identity.HostId,
                HostName: _identity.HostName,
                CertSha256: _identity.CertSha256,
                MediaPort: MediaPort),
            writeLock,
            isBluetooth,
            hostToken).ConfigureAwait(false);
    }

    private async Task HandleSessionClientAsync(
        Stream readStream,
        Stream writeStream,
        SemaphoreSlim writeLock,
        ControlEnvelope request,
        string remoteIp,
        bool isBluetooth,
        CancellationToken hostToken)
    {
        if (!_identity.TryAuthenticateDevice(request.DeviceId, request.AuthToken, out var pairedDevice) || pairedDevice is null)
        {
            await WriteRawControlAsync(
                writeStream,
                new ControlEnvelope("SESSION_RESULT", Accepted: false, Reason: "Device is not paired or token was revoked."),
                writeLock,
                isBluetooth,
                hostToken).ConfigureAwait(false);
            return;
        }

        if (_activeSession is not null)
        {
            await WriteRawControlAsync(
                writeStream,
                new ControlEnvelope("SESSION_RESULT", Accepted: false, Reason: "Another remote session is already active."),
                writeLock,
                isBluetooth,
                hostToken).ConfigureAwait(false);
            return;
        }

        bool approved;
        if (AutoApprovePairedDevices)
        {
            approved = true;
        }
        else
        {
            approved = await RequestUserApprovalAsync(
                "Session",
                pairedDevice.DeviceId,
                pairedDevice.DeviceName,
                remoteIp,
                hostToken).ConfigureAwait(false);
        }

        if (!approved)
        {
            await WriteRawControlAsync(
                writeStream,
                new ControlEnvelope("SESSION_RESULT", Accepted: false, Reason: "Session declined or timed out on Windows host."),
                writeLock,
                isBluetooth,
                hostToken).ConfigureAwait(false);
            return;
        }

        var sessionId = Guid.NewGuid().ToString("N");
        var mediaToken = Convert.ToBase64String(RandomNumberGenerator.GetBytes(24));
        var sessionCts = CancellationTokenSource.CreateLinkedTokenSource(hostToken);

        var sessionRuntime = new ActiveSessionRuntime(
            new ActiveSessionInfo(sessionId, pairedDevice.DeviceId, pairedDevice.DeviceName, remoteIp, DateTimeOffset.UtcNow),
            mediaToken,
            writeStream,
            writeLock,
            isBluetooth,
            sessionCts);
        if (isBluetooth)
        {
            sessionRuntime.AttachMedia(writeStream, writeLock);
        }

        lock (_stateLock)
        {
            if (_activeSession is not null)
            {
                sessionCts.Dispose();
                return;
            }
            _clientScreenEnabled = !isBluetooth;
            _clientAudioEnabled = !isBluetooth;
            _clientClipboardEnabled = true;
            _activeSession = sessionRuntime;
        }

        RaiseStateChanged();

        try
        {
            await SendControlEnvelopeAsync(
                sessionRuntime,
                new ControlEnvelope(
                    "SESSION_RESULT",
                    Accepted: true,
                    SessionId: sessionId,
                    MediaToken: mediaToken,
                    HostId: _identity.HostId,
                    HostName: _identity.HostName,
                    MediaPort: MediaPort,
                    ScreenAllowed: AllowScreenCapture,
                    InputAllowed: AllowInputControl,
                    ClipboardAllowed: AllowClipboardSync,
                    AudioAllowed: !isBluetooth && AllowAudioStreaming,
                    FileTransferAllowed: AllowFileTransfer),
                sessionCts.Token).ConfigureAwait(false);

            StartActiveCapturePipelines(sessionRuntime);
            if (isBluetooth)
            {
                _ = Task.Run(() => RunBluetoothScreenLoopAsync(sessionRuntime), sessionCts.Token);
            }

            while (!sessionCts.Token.IsCancellationRequested)
            {
                ControlEnvelope? msg;
                if (isBluetooth)
                {
                    var tagged = await FrameCodec.ReadTaggedFrameAsync(readStream, sessionCts.Token).ConfigureAwait(false);
                    if (tagged is null) break;
                    if (tagged.Value.FrameType is ProtocolConstants.MediaFrameFileChunk or ProtocolConstants.MediaFrameFileComplete)
                    {
                        await HandleIncomingMediaFrameAsync(sessionRuntime, tagged.Value.FrameType, tagged.Value.Payload)
                            .ConfigureAwait(false);
                        continue;
                    }
                    if (tagged.Value.FrameType != ProtocolConstants.RfcommFrameControlJson) continue;
                    msg = System.Text.Json.JsonSerializer.Deserialize<ControlEnvelope>(
                        tagged.Value.Payload,
                        ProtocolConstants.JsonOptions);
                }
                else
                {
                    msg = await FrameCodec.ReadJsonFrameAsync(readStream, sessionCts.Token).ConfigureAwait(false);
                }

                if (msg is null)
                {
                    break;
                }

                switch (msg.Type)
                {
                    case "MOUSE_EVENT":
                        if (AllowInputControl) _inputService.HandleMouse(msg);
                        break;
                    case "KEY_EVENT":
                        if (AllowInputControl) _inputService.HandleKeyboard(msg);
                        break;
                    case "CLIPBOARD_SET":
                        if (AllowClipboardSync && _clientClipboardEnabled && !string.IsNullOrEmpty(msg.ClipboardText))
                        {
                            _clipboardService.ApplyRemoteClipboard(msg.ClipboardText);
                        }
                        break;
                    case "PING":
                        await SendControlEnvelopeAsync(
                            sessionRuntime,
                            new ControlEnvelope("PONG", Timestamp: msg.Timestamp),
                            sessionCts.Token).ConfigureAwait(false);
                        break;
                    case "STREAM_PREFS":
                        if (msg.MaxWidth.HasValue) _streamMaxWidth = Math.Clamp(msg.MaxWidth.Value, 640, 1920);
                        if (msg.JpegQuality.HasValue) _streamJpegQuality = Math.Clamp(msg.JpegQuality.Value, 35, 90);
                        if (msg.TargetFps.HasValue) _streamTargetFps = Math.Clamp(msg.TargetFps.Value, 2, 30);
                        if (msg.ScreenEnabled.HasValue) _clientScreenEnabled = msg.ScreenEnabled.Value;
                        if (msg.AudioEnabled.HasValue) _clientAudioEnabled = !isBluetooth && msg.AudioEnabled.Value;
                        if (msg.ClipboardEnabled.HasValue) _clientClipboardEnabled = msg.ClipboardEnabled.Value;
                        break;
                    case "FILE_LIST_REQUEST":
                        await SendSharedFileListAsync(sessionRuntime).ConfigureAwait(false);
                        break;
                    case "FILE_PULL_REQUEST":
                        await HandleFilePullAsync(sessionRuntime, msg.FileName).ConfigureAwait(false);
                        break;
                    case "FILE_PUSH_OFFER":
                        await HandleFilePushOfferAsync(sessionRuntime, msg).ConfigureAwait(false);
                        break;
                    case "DISCONNECT":
                        sessionCts.Cancel();
                        break;
                }
            }
        }
        catch
        {
            // Session ended or connection closed.
        }
        finally
        {
            lock (_stateLock)
            {
                if (ReferenceEquals(_activeSession, sessionRuntime))
                {
                    DisconnectActiveSessionInternal("Client disconnected.");
                }
            }
            RaiseStateChanged();
        }
    }

    private async Task RunBluetoothScreenLoopAsync(ActiveSessionRuntime session)
    {
        var token = session.Cts.Token;
        try
        {
            while (!token.IsCancellationRequested)
            {
                if (AllowScreenCapture && _clientScreenEnabled)
                {
                    var btMaxWidth = Math.Min(_streamMaxWidth, 800);
                    var btQuality = Math.Min(_streamJpegQuality, 45);
                    var frame = _screenCapture.CaptureFrame(btMaxWidth, btQuality);
                    if (frame is not null && session.MediaStream is not null && session.MediaWriteLock is not null)
                    {
                        var payload = FrameCodec.BuildScreenPayload(frame.Width, frame.Height, frame.JpegBytes);
                        await FrameCodec.WriteMediaFrameAsync(
                            session.MediaStream,
                            ProtocolConstants.MediaFrameScreenJpeg,
                            payload,
                            session.MediaWriteLock,
                            token).ConfigureAwait(false);
                    }
                }
                await Task.Delay(AllowScreenCapture && _clientScreenEnabled ? 250 : 300, token).ConfigureAwait(false);
            }
        }
        catch
        {
            // Bluetooth stream stopped.
        }
    }

    private async Task HandleMediaClientAsync(TcpClient tcpClient, CancellationToken hostToken)
    {
        tcpClient.NoDelay = true;
        var mediaWriteLock = new SemaphoreSlim(1, 1);

        try
        {
            using (tcpClient)
            await using (var ssl = new SslStream(tcpClient.GetStream(), leaveInnerStreamOpen: false))
            {
                await ssl.AuthenticateAsServerAsync(
                    new SslServerAuthenticationOptions
                    {
                        ServerCertificate = _identity.Certificate,
                        ClientCertificateRequired = false,
                        EnabledSslProtocols = SslProtocols.Tls12 | SslProtocols.Tls13,
                        CertificateRevocationCheckMode = System.Security.Cryptography.X509Certificates.X509RevocationMode.NoCheck,
                    },
                    hostToken).ConfigureAwait(false);

                var auth = await FrameCodec.ReadJsonFrameAsync(ssl, hostToken).ConfigureAwait(false);
                if (auth is null || !string.Equals(auth.Type, "MEDIA_AUTH", StringComparison.Ordinal))
                {
                    return;
                }

                var session = _activeSession;
                if (session is null ||
                    !string.Equals(session.Info.SessionId, auth.SessionId, StringComparison.Ordinal) ||
                    !FixedTimeEquals(session.MediaToken, auth.MediaToken))
                {
                    return;
                }

                session.AttachMedia(ssl, mediaWriteLock);
                var token = session.Cts.Token;
                _ = Task.Run(() => ReadMediaFramesFromPhoneAsync(ssl, session, token), token);

                while (!token.IsCancellationRequested)
                {
                    if (AllowScreenCapture && _clientScreenEnabled)
                    {
                        var frame = _screenCapture.CaptureFrame(_streamMaxWidth, _streamJpegQuality);
                        if (frame is not null)
                        {
                            var payload = FrameCodec.BuildScreenPayload(frame.Width, frame.Height, frame.JpegBytes);
                            await FrameCodec.WriteMediaFrameAsync(
                                ssl,
                                ProtocolConstants.MediaFrameScreenJpeg,
                                payload,
                                mediaWriteLock,
                                token).ConfigureAwait(false);
                        }
                    }

                    var frameDelayMs = (AllowScreenCapture && _clientScreenEnabled)
                        ? Math.Max(33, 1000 / Math.Clamp(_streamTargetFps, 4, 30))
                        : 250;
                    await Task.Delay(frameDelayMs, token).ConfigureAwait(false);
                }
            }
        }
        catch
        {
            // Media stream ended.
        }
        finally
        {
            mediaWriteLock.Dispose();
        }
    }

    private void StartActiveCapturePipelines(ActiveSessionRuntime session)
    {
        _clipboardService.Start(text =>
        {
            if (!AllowClipboardSync || !_clientClipboardEnabled || session.Cts.IsCancellationRequested) return;
            _ = Task.Run(async () =>
            {
                try
                {
                    await SendControlEnvelopeAsync(
                        session,
                        new ControlEnvelope("CLIPBOARD_SET", ClipboardText: text),
                        session.Cts.Token).ConfigureAwait(false);
                }
                catch { }
            });
        });

        if (!session.IsBluetooth)
        {
            _audioCapture.Start((sampleRate, channels, pcm16) =>
            {
                if (!AllowAudioStreaming || !_clientAudioEnabled || session.Cts.IsCancellationRequested) return;
                var media = session.MediaStream;
                var mediaLock = session.MediaWriteLock;
                if (media is null || mediaLock is null) return;

                var payload = FrameCodec.BuildAudioPayload(sampleRate, channels, 16, pcm16);
                try
                {
                    FrameCodec.WriteMediaFrameAsync(
                        media,
                        ProtocolConstants.MediaFrameAudioPcm16,
                        payload,
                        mediaLock,
                        session.Cts.Token).GetAwaiter().GetResult();
                }
                catch { }
            });
        }
    }

    private void DisconnectActiveSessionInternal(string reason)
    {
        var session = _activeSession;
        _activeSession = null;
        if (session is null)
        {
            return;
        }

        _audioCapture.Stop();
        _clipboardService.Stop();
        foreach (var kv in _incomingUploads)
        {
            if (_incomingUploads.TryRemove(kv.Key, out var upload))
            {
                try { if (File.Exists(upload.TempPath)) File.Delete(upload.TempPath); } catch { }
                upload.Dispose();
            }
        }
        try
        {
            SendControlEnvelopeAsync(
                session,
                new ControlEnvelope("DISCONNECT", Reason: reason),
                CancellationToken.None).Wait(250);
        }
        catch { }

        try { session.Cts.Cancel(); } catch { }
        try { session.Cts.Dispose(); } catch { }
    }

    private async Task NotifyCapabilitiesAsync()
    {
        var session = _activeSession;
        if (session is null || session.Cts.IsCancellationRequested) return;

        try
        {
            await SendControlEnvelopeAsync(
                session,
                new ControlEnvelope(
                    "CAPABILITIES_UPDATE",
                    ScreenAllowed: AllowScreenCapture,
                    InputAllowed: AllowInputControl,
                    ClipboardAllowed: AllowClipboardSync,
                    AudioAllowed: !session.IsBluetooth && AllowAudioStreaming,
                    FileTransferAllowed: AllowFileTransfer),
                session.Cts.Token).ConfigureAwait(false);
        }
        catch { }
    }

    private async Task<bool> RequestUserApprovalAsync(
        string kind,
        string deviceId,
        string deviceName,
        string remoteIp,
        CancellationToken hostToken)
    {
        var requestId = Guid.NewGuid().ToString("N");
        var entry = new PendingApprovalEntry(
            new PendingAccessRequest(requestId, kind, deviceId, deviceName, remoteIp, DateTimeOffset.Now),
            new TaskCompletionSource<bool>(TaskCreationOptions.RunContinuationsAsynchronously));

        _pendingApprovals[requestId] = entry;
        RaiseStateChanged();

        using var timeoutCts = CancellationTokenSource.CreateLinkedTokenSource(hostToken);
        timeoutCts.CancelAfter(TimeSpan.FromSeconds(60));
        using var reg = timeoutCts.Token.Register(() =>
        {
            _pendingApprovals.TryRemove(requestId, out _);
            entry.Completion.TrySetResult(false);
            RaiseStateChanged();
        });

        try
        {
            return await entry.Completion.Task.ConfigureAwait(false);
        }
        finally
        {
            _pendingApprovals.TryRemove(requestId, out _);
            RaiseStateChanged();
        }
    }

    private void RaiseStateChanged()
    {
        StateChanged?.Invoke(this, GetCurrentState());
    }

    private static bool FixedTimeEquals(string expected, string? actual)
    {
        if (actual is null) return false;
        var a = Encoding.UTF8.GetBytes(expected);
        var b = Encoding.UTF8.GetBytes(actual);
        return a.Length == b.Length && CryptographicOperations.FixedTimeEquals(a, b);
    }

    private static IReadOnlyList<string> GetLocalIpv4Addresses()
    {
        var results = new List<string>();
        foreach (var ni in NetworkInterface.GetAllNetworkInterfaces())
        {
            if (ni.OperationalStatus != OperationalStatus.Up ||
                ni.NetworkInterfaceType == NetworkInterfaceType.Loopback)
            {
                continue;
            }

            foreach (var ua in ni.GetIPProperties().UnicastAddresses)
            {
                if (ua.Address.AddressFamily == AddressFamily.InterNetwork)
                {
                    results.Add(ua.Address.ToString());
                }
            }
        }
        return results;
    }

    public void Dispose() => StopHost();

    private sealed record PendingApprovalEntry(
        PendingAccessRequest Request,
        TaskCompletionSource<bool> Completion);

    private sealed class ActiveSessionRuntime
    {
        public ActiveSessionRuntime(
            ActiveSessionInfo info,
            string mediaToken,
            Stream controlStream,
            SemaphoreSlim controlWriteLock,
            bool isBluetooth,
            CancellationTokenSource cts)
        {
            Info = info;
            MediaToken = mediaToken;
            ControlStream = controlStream;
            ControlWriteLock = controlWriteLock;
            IsBluetooth = isBluetooth;
            Cts = cts;
        }

        public ActiveSessionInfo Info { get; }
        public string MediaToken { get; }
        public Stream ControlStream { get; }
        public SemaphoreSlim ControlWriteLock { get; }
        public bool IsBluetooth { get; }
        public CancellationTokenSource Cts { get; }
        public Stream? MediaStream { get; private set; }
        public SemaphoreSlim? MediaWriteLock { get; private set; }

        public void AttachMedia(Stream mediaStream, SemaphoreSlim mediaWriteLock)
        {
            MediaStream = mediaStream;
            MediaWriteLock = mediaWriteLock;
        }
    }

    private sealed class IncomingFileUpload : IDisposable
    {
        public IncomingFileUpload(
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
        public SemaphoreSlim WriteLock { get; } = new(1, 1);
        public long ReceivedBytes { get; set; }

        public void Dispose()
        {
            try { Stream.Dispose(); } catch { }
            try { Sha.Dispose(); } catch { }
            try { WriteLock.Dispose(); } catch { }
        }
    }
}
