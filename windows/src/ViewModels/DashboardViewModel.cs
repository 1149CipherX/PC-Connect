using System.Collections.ObjectModel;
using System.ComponentModel;
using System.Diagnostics;
using System.Net.Sockets;
using System.Runtime.CompilerServices;
using System.Windows;
using System.Windows.Threading;
using Microsoft.Win32;
using PcConnect.WindowsHost.Security;
using PcConnect.WindowsHost.Services;

namespace PcConnect.WindowsHost.ViewModels;

public sealed class PairedDeviceItem
{
    public required string DeviceId { get; init; }
    public required string DeviceName { get; init; }
    public required string PairedAtDisplay { get; init; }
}

public sealed class PendingRequestItem
{
    public required string RequestId { get; init; }
    public required string Kind { get; init; }
    public required string DeviceName { get; init; }
    public required string RemoteEndpoint { get; init; }
    public required string Summary { get; init; }
}

public sealed class DashboardViewModel : INotifyPropertyChanged
{
    private readonly PcConnectHostEngine _engine;
    private readonly WindowsSettingsStore _settingsStore = new();
    private readonly HostUiSettings _settings;
    private readonly RemoteUpdateService _updater = new();
    private readonly Action<HostThemeStyle, bool>? _onThemeChanged;
    private readonly Action<string, string, bool>? _onNotify;
    private readonly Action? _onOpenPhoneViewer;
    private readonly Action? _onShutdownRequested;
    private readonly Dispatcher? _dispatcher;
    private readonly HashSet<string> _notifiedRequestIds = new();
    private RemoteReleaseInfo? _pendingRelease;
    private string? _lastActiveDeviceName;
    private int _lastPairedCount = -1;

    private bool _isHostRunning;
    private string _hostStatus = "Offline";
    private string _hostStatusBadge = "HOST OFFLINE";
    private string _hostDetail = "Host is offline. Click Start host to enable LAN discovery, pairing, and TLS control/media listeners.";
    private string _lastChecked = "Not checked yet";
    private string _refreshMessage = "Host is idle.";
    private string _pairingPin = "------";
    private string _certFingerprint = string.Empty;
    private string _localAddresses = "No active LAN IPv4";
    private string _activeSessionSummary = "No active remote session.";
    private bool _hasActiveSession;
    private bool _isRefreshing;
    private bool _isDarkTheme;
    private HostThemeMode _themeMode = HostThemeMode.FollowSystem;
    private HostThemeStyle _themeStyle = HostThemeStyle.NeonTech;
    private bool _notificationsEnabled = true;
    private bool _confirmOnLeave = true;
    private bool _minimizeToTrayOnClose;
    private string _updateRepo = RemoteUpdateService.DefaultRepo;
    private string _updateStatusMessage = $"Current version v{RemoteUpdateService.GetCurrentVersionString()} · Ready to check GitHub Releases";
    private bool _isCheckingUpdate;
    private bool _isDownloadingUpdate;
    private bool _isUpdateAvailable;
    private int _updateProgress;
    private bool _hasNotificationBanner;
    private string _notificationTitle = string.Empty;
    private string _notificationBody = string.Empty;
    private string _copyPinLabel = "Copy PIN";
    private string _copyFingerprintLabel = "Copy fingerprint";
    private string _copyFirewallLabel = "Copy firewall command";
    private string _bluetoothStatus = "Bluetooth offline";
    private bool _showTroubleshootPanel;

    public DashboardViewModel(
        PcConnectHostEngine engine,
        Action<HostThemeStyle, bool>? onThemeChanged = null,
        Action<string, string, bool>? onNotify = null,
        Action? onOpenPhoneViewer = null,
        Action? onShutdownRequested = null)
    {
        _engine = engine ?? throw new ArgumentNullException(nameof(engine));
        _onThemeChanged = onThemeChanged;
        _onNotify = onNotify;
        _onOpenPhoneViewer = onOpenPhoneViewer;
        _onShutdownRequested = onShutdownRequested;
        _dispatcher = System.Windows.Application.Current?.Dispatcher;

        _settings = _settingsStore.Load();
        _themeMode = _settings.ThemeMode;
        _themeStyle = _settings.ThemeStyle;
        _notificationsEnabled = _settings.NotificationsEnabled;
        _confirmOnLeave = _settings.ConfirmOnLeave;
        _minimizeToTrayOnClose = _settings.MinimizeToTrayOnClose;
        _updateRepo = _settings.UpdateRepo;
        _isDarkTheme = ResolveEffectiveDarkMode(_themeMode);

        ToggleHostCommand = new RelayCommand(ToggleHost);
        RefreshCommand = new RelayCommand(() => _ = RefreshStatusAsync(), () => !IsRefreshing);
        RotatePinCommand = new RelayCommand(() => _engine.RotatePin());
        ToggleThemeCommand = new RelayCommand(CycleThemeMode);
        CycleThemeStyleCommand = new RelayCommand(CycleThemeStyle);
        SelectThemeStyleCommand = new RelayCommand<string>(SelectThemeStyleByName);
        OpenPhoneViewerCommand = new RelayCommand(() => _onOpenPhoneViewer?.Invoke());
        DismissNotificationCommand = new RelayCommand(() => HasNotificationBanner = false);
        OpenUrlCommand = new RelayCommand<string>(OpenExternalUrl);
        CheckUpdateCommand = new RelayCommand(() => _ = CheckForUpdatesAsync(), () => !IsCheckingUpdate && !IsDownloadingUpdate);
        ApplyUpdateCommand = new RelayCommand(() => _ = DownloadAndInstallUpdateAsync(), () => IsUpdateAvailable && !IsDownloadingUpdate);
        CopyPinCommand = new RelayCommand(() => _ = CopyTextWithFeedbackAsync(PairingPin, isPin: true));
        CopyFingerprintCommand = new RelayCommand(() => _ = CopyTextWithFeedbackAsync(CertFingerprint, isPin: false));
        CopyFirewallCommand = new RelayCommand(() => _ = CopyFirewallRuleAsync());
        AllowFirewallCommand = new RelayCommand(() => _ = AllowFirewallAsync());
        ToggleTroubleshootCommand = new RelayCommand(() => ShowTroubleshootPanel = !ShowTroubleshootPanel);
        SendFileCommand = new RelayCommand(() => _ = SendFileDialogAsync(), () => HasActiveSession);
        BrowseSharedFolderCommand = new RelayCommand(BrowseSharedFolder);
        OpenReceivedFolderCommand = new RelayCommand(OpenReceivedFolder);
        DisconnectSessionCommand = new RelayCommand(DisconnectWithLeaveCheck, () => HasActiveSession);
        AcceptRequestCommand = new RelayCommand<string>(id => HandleDecision(id, RequestDecision.Accept));
        RejectRequestCommand = new RelayCommand<string>(id => HandleDecision(id, RequestDecision.Reject));
        RevokeDeviceCommand = new RelayCommand<string>(id =>
        {
            if (!string.IsNullOrWhiteSpace(id)) _engine.RevokePairedDevice(id);
        });

        SystemEvents.UserPreferenceChanged += OnSystemPreferenceChanged;
        _onThemeChanged?.Invoke(ThemeStyle, IsDarkTheme);

        _engine.StateChanged += OnEngineStateChanged;
        _engine.FileSavedOnPc += (fileName, fullPath) =>
        {
            _dispatcher?.BeginInvoke(() =>
            {
                RefreshMessage = $"Saved on PC: {fileName}";
                PublishNotification("File Saved on PC", $"{fileName} saved to {_engine.ReceivedFolderPath}", isError: false);
            });
        };
        ApplyEngineState(_engine.GetCurrentState());

        // Start listening automatically on launch so opening this single PC file is immediately ready to connect.
        if (!_engine.IsRunning)
        {
            ToggleHost();
        }
    }

    public ObservableCollection<PairedDeviceItem> PairedDevices { get; } = new();
    public ObservableCollection<PendingRequestItem> PendingRequests { get; } = new();

    public bool IsHostRunning
    {
        get => _isHostRunning;
        private set
        {
            if (SetProperty(ref _isHostRunning, value))
            {
                PropertyChanged?.Invoke(this, new PropertyChangedEventArgs(nameof(HostToggleLabel)));
            }
        }
    }

    public string HostToggleLabel => IsHostRunning ? "Stop host" : "Start host";

    public string HostStatus
    {
        get => _hostStatus;
        private set => SetProperty(ref _hostStatus, value);
    }

    public string HostStatusBadge
    {
        get => _hostStatusBadge;
        private set => SetProperty(ref _hostStatusBadge, value);
    }

    public string HostDetail
    {
        get => _hostDetail;
        private set => SetProperty(ref _hostDetail, value);
    }

    public string LastChecked
    {
        get => _lastChecked;
        private set => SetProperty(ref _lastChecked, value);
    }

    public string RefreshMessage
    {
        get => _refreshMessage;
        private set => SetProperty(ref _refreshMessage, value);
    }

    public string PairingPin
    {
        get => _pairingPin;
        private set => SetProperty(ref _pairingPin, value);
    }

    public string CertFingerprint
    {
        get => _certFingerprint;
        private set => SetProperty(ref _certFingerprint, value);
    }

    public string LocalAddresses
    {
        get => _localAddresses;
        private set => SetProperty(ref _localAddresses, value);
    }

    public bool HasActiveSession
    {
        get => _hasActiveSession;
        private set
        {
            if (SetProperty(ref _hasActiveSession, value))
            {
                DisconnectSessionCommand.RaiseCanExecuteChanged();
                SendFileCommand.RaiseCanExecuteChanged();
                PropertyChanged?.Invoke(this, new PropertyChangedEventArgs(nameof(ConnectedDeviceCount)));
            }
        }
    }

    public string ActiveSessionSummary
    {
        get => _activeSessionSummary;
        private set => SetProperty(ref _activeSessionSummary, value);
    }

    public bool IsRefreshing
    {
        get => _isRefreshing;
        private set
        {
            if (SetProperty(ref _isRefreshing, value))
            {
                RefreshCommand.RaiseCanExecuteChanged();
            }
        }
    }

    public bool IsDarkTheme
    {
        get => _isDarkTheme;
        private set
        {
            if (SetProperty(ref _isDarkTheme, value))
            {
                PropertyChanged?.Invoke(this, new PropertyChangedEventArgs(nameof(ThemeToggleLabel)));
            }
        }
    }

    public HostThemeMode ThemeMode
    {
        get => _themeMode;
        private set
        {
            if (SetProperty(ref _themeMode, value))
            {
                PropertyChanged?.Invoke(this, new PropertyChangedEventArgs(nameof(ThemeToggleLabel)));
            }
        }
    }

    public string ThemeToggleLabel => ThemeMode switch
    {
        HostThemeMode.FollowSystem => IsDarkTheme ? "Follow System (Dark)" : "Follow System (Light)",
        HostThemeMode.Light => "Mode: Light",
        HostThemeMode.Dark => "Mode: Dark",
        _ => "Follow System",
    };

    public HostThemeStyle ThemeStyle
    {
        get => _themeStyle;
        private set
        {
            if (SetProperty(ref _themeStyle, value))
            {
                PropertyChanged?.Invoke(this, new PropertyChangedEventArgs(nameof(ThemeStyleLabel)));
            }
        }
    }

    public string ThemeStyleLabel => $"Style: {App.GetThemeDisplayName(ThemeStyle)}";

    public bool NotificationsEnabled
    {
        get => _notificationsEnabled;
        set
        {
            if (SetProperty(ref _notificationsEnabled, value))
            {
                SaveCurrentSettings();
            }
        }
    }

    public bool ConfirmOnLeave
    {
        get => _confirmOnLeave;
        set
        {
            if (SetProperty(ref _confirmOnLeave, value))
            {
                SaveCurrentSettings();
            }
        }
    }

    public bool MinimizeToTrayOnClose
    {
        get => _minimizeToTrayOnClose;
        set
        {
            if (SetProperty(ref _minimizeToTrayOnClose, value))
            {
                SaveCurrentSettings();
            }
        }
    }

    public string AppVersionDisplay => $"v{RemoteUpdateService.GetCurrentVersionString()}";

    public string UpdateRepo
    {
        get => _updateRepo;
        set
        {
            if (SetProperty(ref _updateRepo, value))
            {
                SaveCurrentSettings();
            }
        }
    }

    public string UpdateStatusMessage
    {
        get => _updateStatusMessage;
        private set => SetProperty(ref _updateStatusMessage, value);
    }

    public bool IsCheckingUpdate
    {
        get => _isCheckingUpdate;
        private set
        {
            if (SetProperty(ref _isCheckingUpdate, value))
            {
                CheckUpdateCommand.RaiseCanExecuteChanged();
            }
        }
    }

    public bool IsDownloadingUpdate
    {
        get => _isDownloadingUpdate;
        private set
        {
            if (SetProperty(ref _isDownloadingUpdate, value))
            {
                CheckUpdateCommand.RaiseCanExecuteChanged();
                ApplyUpdateCommand.RaiseCanExecuteChanged();
            }
        }
    }

    public bool IsUpdateAvailable
    {
        get => _isUpdateAvailable;
        private set
        {
            if (SetProperty(ref _isUpdateAvailable, value))
            {
                ApplyUpdateCommand.RaiseCanExecuteChanged();
            }
        }
    }

    public int UpdateProgress
    {
        get => _updateProgress;
        private set => SetProperty(ref _updateProgress, value);
    }

    public bool HasNotificationBanner
    {
        get => _hasNotificationBanner;
        private set => SetProperty(ref _hasNotificationBanner, value);
    }

    public string NotificationTitle
    {
        get => _notificationTitle;
        private set => SetProperty(ref _notificationTitle, value);
    }

    public string NotificationBody
    {
        get => _notificationBody;
        private set => SetProperty(ref _notificationBody, value);
    }

    public string CopyPinLabel
    {
        get => _copyPinLabel;
        private set => SetProperty(ref _copyPinLabel, value);
    }

    public string CopyFingerprintLabel
    {
        get => _copyFingerprintLabel;
        private set => SetProperty(ref _copyFingerprintLabel, value);
    }

    public string CopyFirewallLabel
    {
        get => _copyFirewallLabel;
        private set => SetProperty(ref _copyFirewallLabel, value);
    }

    public string BluetoothStatus
    {
        get => _bluetoothStatus;
        private set => SetProperty(ref _bluetoothStatus, value);
    }

    public bool ShowTroubleshootPanel
    {
        get => _showTroubleshootPanel;
        set
        {
            if (SetProperty(ref _showTroubleshootPanel, value))
            {
                PropertyChanged?.Invoke(this, new PropertyChangedEventArgs(nameof(TroubleshootToggleLabel)));
            }
        }
    }

    public string TroubleshootToggleLabel => ShowTroubleshootPanel ? "Hide troubleshoot" : "Troubleshoot";

    public bool AllowScreenCapture
    {
        get => _engine.AllowScreenCapture;
        set
        {
            if (_engine.AllowScreenCapture != value)
            {
                _engine.AllowScreenCapture = value;
                PropertyChanged?.Invoke(this, new PropertyChangedEventArgs(nameof(AllowScreenCapture)));
                PropertyChanged?.Invoke(this, new PropertyChangedEventArgs(nameof(ScreenCaptureStatus)));
            }
        }
    }

    public bool AllowInputControl
    {
        get => _engine.AllowInputControl;
        set
        {
            if (_engine.AllowInputControl != value)
            {
                _engine.AllowInputControl = value;
                PropertyChanged?.Invoke(this, new PropertyChangedEventArgs(nameof(AllowInputControl)));
                PropertyChanged?.Invoke(this, new PropertyChangedEventArgs(nameof(InputControlStatus)));
            }
        }
    }

    public bool AllowClipboardSync
    {
        get => _engine.AllowClipboardSync;
        set
        {
            if (_engine.AllowClipboardSync != value)
            {
                _engine.AllowClipboardSync = value;
                PropertyChanged?.Invoke(this, new PropertyChangedEventArgs(nameof(AllowClipboardSync)));
                PropertyChanged?.Invoke(this, new PropertyChangedEventArgs(nameof(ClipboardSyncStatus)));
            }
        }
    }

    public bool AllowAudioStreaming
    {
        get => _engine.AllowAudioStreaming;
        set
        {
            if (_engine.AllowAudioStreaming != value)
            {
                _engine.AllowAudioStreaming = value;
                PropertyChanged?.Invoke(this, new PropertyChangedEventArgs(nameof(AllowAudioStreaming)));
                PropertyChanged?.Invoke(this, new PropertyChangedEventArgs(nameof(AudioStreamingStatus)));
            }
        }
    }

    public bool AllowFileTransfer
    {
        get => _engine.AllowFileTransfer;
        set
        {
            if (_engine.AllowFileTransfer != value)
            {
                _engine.AllowFileTransfer = value;
                PropertyChanged?.Invoke(this, new PropertyChangedEventArgs(nameof(AllowFileTransfer)));
                PropertyChanged?.Invoke(this, new PropertyChangedEventArgs(nameof(FileTransferStatus)));
            }
        }
    }

    public bool AutoApprovePairedDevices
    {
        get => _engine.AutoApprovePairedDevices;
        set
        {
            if (_engine.AutoApprovePairedDevices != value)
            {
                _engine.AutoApprovePairedDevices = value;
                PropertyChanged?.Invoke(this, new PropertyChangedEventArgs(nameof(AutoApprovePairedDevices)));
                PropertyChanged?.Invoke(this, new PropertyChangedEventArgs(nameof(AutoApproveStatus)));
            }
        }
    }

    public string SharedFolderPath => _engine.SharedFolderPath;
    public string ReceivedFolderPath => _engine.ReceivedFolderPath;

    public int ConnectedDeviceCount => HasActiveSession ? 1 : 0;
    public int PairedDeviceCount => PairedDevices.Count;
    public int PendingRequestCount => PendingRequests.Count;
    public bool HasNoPairedDevices => PairedDevices.Count == 0;
    public bool HasNoPendingRequests => PendingRequests.Count == 0;

    public string ScreenCaptureStatus => AllowScreenCapture ? "Enabled (BitBlt JPEG)" : "Paused by host";
    public string InputControlStatus => AllowInputControl ? "Enabled (Win32 SendInput)" : "Paused by host";
    public string ClipboardSyncStatus => AllowClipboardSync ? "Enabled (Text sync)" : "Paused by host";
    public string AudioStreamingStatus => AllowAudioStreaming ? "Enabled (WASAPI Loopback)" : "Paused by host";
    public string FileTransferStatus => AllowFileTransfer ? "Enabled (Save on PC & Phone)" : "Paused by host";
    public string AutoApproveStatus => AutoApprovePairedDevices
        ? "Verified phones reconnect directly"
        : "Prompt Accept on every connect";
    public string SecureTransportStatus => IsHostRunning
        ? $"TLS 1.2/1.3 (:{_engine.ControlPort} / :{_engine.MediaPort})"
        : "Standby (Start host to listen)";

    public RelayCommand ToggleHostCommand { get; }
    public RelayCommand RefreshCommand { get; }
    public RelayCommand RotatePinCommand { get; }
    public RelayCommand ToggleThemeCommand { get; }
    public RelayCommand CycleThemeStyleCommand { get; }
    public RelayCommand<string> SelectThemeStyleCommand { get; }
    public RelayCommand OpenPhoneViewerCommand { get; }
    public RelayCommand DismissNotificationCommand { get; }
    public RelayCommand<string> OpenUrlCommand { get; }
    public RelayCommand CheckUpdateCommand { get; }
    public RelayCommand ApplyUpdateCommand { get; }
    public RelayCommand CopyPinCommand { get; }
    public RelayCommand CopyFingerprintCommand { get; }
    public RelayCommand CopyFirewallCommand { get; }
    public RelayCommand AllowFirewallCommand { get; }
    public RelayCommand ToggleTroubleshootCommand { get; }
    public RelayCommand SendFileCommand { get; }
    public RelayCommand BrowseSharedFolderCommand { get; }
    public RelayCommand OpenReceivedFolderCommand { get; }
    public RelayCommand DisconnectSessionCommand { get; }
    public RelayCommand<string> AcceptRequestCommand { get; }
    public RelayCommand<string> RejectRequestCommand { get; }
    public RelayCommand<string> RevokeDeviceCommand { get; }

    public event PropertyChangedEventHandler? PropertyChanged;

    private void ToggleHost()
    {
        try
        {
            if (_engine.IsRunning)
            {
                _engine.StopHost();
                RefreshMessage = "Host stopped. All listeners closed.";
            }
            else
            {
                _engine.StartHost();
                RefreshMessage = $"Host online on ports {_engine.ControlPort}/{_engine.MediaPort} (LAN UDP {_engine.DiscoveryPort}).";
                PublishNotification("PC Connect Host Online", RefreshMessage, isError: false);
            }
        }
        catch (SocketException ex) when (ex.SocketErrorCode == SocketError.AddressAlreadyInUse)
        {
            RefreshMessage = "Port 48250-48252 is already in use. Close any other PC Connect Host window and retry.";
            ShowTroubleshootPanel = true;
            PublishNotification("Port Conflict Detected", RefreshMessage, isError: true);
        }
        catch (Exception ex)
        {
            RefreshMessage = $"Could not start host: {ex.Message}";
            ShowTroubleshootPanel = true;
            PublishNotification("Host Start Failed", RefreshMessage, isError: true);
        }
    }

    private void CycleThemeMode()
    {
        ThemeMode = ThemeMode switch
        {
            HostThemeMode.FollowSystem => HostThemeMode.Light,
            HostThemeMode.Light => HostThemeMode.Dark,
            _ => HostThemeMode.FollowSystem,
        };
        IsDarkTheme = ResolveEffectiveDarkMode(ThemeMode);
        _onThemeChanged?.Invoke(ThemeStyle, IsDarkTheme);
        SaveCurrentSettings();
    }

    private void CycleThemeStyle()
    {
        var values = Enum.GetValues<HostThemeStyle>();
        var next = values[(Array.IndexOf(values, ThemeStyle) + 1) % values.Length];
        ThemeStyle = next;
        _onThemeChanged?.Invoke(ThemeStyle, IsDarkTheme);
        SaveCurrentSettings();
    }

    private void SelectThemeStyleByName(string? name)
    {
        if (string.IsNullOrWhiteSpace(name) || !Enum.TryParse<HostThemeStyle>(name, out var parsed)) return;
        ThemeStyle = parsed;
        _onThemeChanged?.Invoke(ThemeStyle, IsDarkTheme);
        SaveCurrentSettings();
    }

    private void OnSystemPreferenceChanged(object sender, UserPreferenceChangedEventArgs e)
    {
        if (ThemeMode != HostThemeMode.FollowSystem) return;
        _dispatcher?.BeginInvoke(() =>
        {
            var nextDark = ResolveEffectiveDarkMode(HostThemeMode.FollowSystem);
            if (nextDark != IsDarkTheme)
            {
                IsDarkTheme = nextDark;
                _onThemeChanged?.Invoke(ThemeStyle, IsDarkTheme);
            }
        });
    }

    private static bool ResolveEffectiveDarkMode(HostThemeMode mode) => mode switch
    {
        HostThemeMode.Light => false,
        HostThemeMode.Dark => true,
        _ => WindowsSettingsStore.IsWindowsSystemDark(),
    };

    private void SaveCurrentSettings()
    {
        _settings.ThemeMode = ThemeMode;
        _settings.ThemeStyle = ThemeStyle;
        _settings.NotificationsEnabled = NotificationsEnabled;
        _settings.ConfirmOnLeave = ConfirmOnLeave;
        _settings.MinimizeToTrayOnClose = MinimizeToTrayOnClose;
        _settings.UpdateRepo = string.IsNullOrWhiteSpace(UpdateRepo) ? RemoteUpdateService.DefaultRepo : UpdateRepo.Trim();
        _settingsStore.Save(_settings);
    }

    private void DisconnectWithLeaveCheck()
    {
        if (!HasActiveSession) return;
        if (ConfirmOnLeave)
        {
            var choice = System.Windows.MessageBox.Show(
                $"A remote session is active ({ActiveSessionSummary}).\n\nLeave & disconnect now, or Stay connected?",
                "Leave or Stay — PC Connect",
                MessageBoxButton.YesNo,
                MessageBoxImage.Question,
                MessageBoxResult.No);
            if (choice != MessageBoxResult.Yes) return;
        }
        _engine.DisconnectActiveSession();
    }

    private static void OpenExternalUrl(string? url)
    {
        if (string.IsNullOrWhiteSpace(url)) return;
        try
        {
            Process.Start(new ProcessStartInfo(url) { UseShellExecute = true });
        }
        catch
        {
        }
    }

    private async Task CheckForUpdatesAsync()
    {
        if (IsCheckingUpdate) return;
        IsCheckingUpdate = true;
        UpdateStatusMessage = "Checking GitHub Releases…";
        try
        {
            var (available, release, msg) = await _updater.CheckForUpdateAsync(UpdateRepo);
            _pendingRelease = release;
            IsUpdateAvailable = available;
            UpdateStatusMessage = msg;
            if (available)
            {
                PublishNotification("Update Available", msg, isError: false);
            }
        }
        finally
        {
            IsCheckingUpdate = false;
        }
    }

    private async Task DownloadAndInstallUpdateAsync()
    {
        var release = _pendingRelease;
        if (release is null || IsDownloadingUpdate) return;

        if (string.IsNullOrWhiteSpace(release.WindowsExeAssetUrl))
        {
            UpdateStatusMessage = "Release has no .exe asset — opening GitHub Releases page.";
            OpenExternalUrl(release.HtmlUrl);
            return;
        }

        IsDownloadingUpdate = true;
        UpdateProgress = 0;
        UpdateStatusMessage = $"Downloading {release.TagName}…";
        try
        {
            var (ok, msg) = await _updater.DownloadAndApplyExeUpdateAsync(
                release,
                pct => _dispatcher?.BeginInvoke(() =>
                {
                    UpdateProgress = pct;
                    UpdateStatusMessage = $"Downloading {release.TagName}… {pct}%";
                }));
            UpdateStatusMessage = msg;
            if (ok)
            {
                _onShutdownRequested?.Invoke();
            }
            else
            {
                OpenExternalUrl(release.HtmlUrl);
            }
        }
        finally
        {
            IsDownloadingUpdate = false;
        }
    }

    public void Cleanup()
    {
        SystemEvents.UserPreferenceChanged -= OnSystemPreferenceChanged;
        SaveCurrentSettings();
    }

    private void PublishNotification(string title, string body, bool isError)
    {
        NotificationTitle = title;
        NotificationBody = body;
        HasNotificationBanner = true;
        if (NotificationsEnabled)
        {
            _onNotify?.Invoke(title, body, isError);
        }
    }

    private async Task SendFileDialogAsync()
    {
        var dialog = new Microsoft.Win32.OpenFileDialog
        {
            Title = "Choose a file to save on your phone",
            CheckFileExists = true,
            Multiselect = false,
        };
        if (dialog.ShowDialog() != true) return;

        var (_, message) = await _engine.SendFileToPhoneAsync(dialog.FileName);
        RefreshMessage = message;
        PublishNotification("File Transfer", message, isError: false);
    }

    private void BrowseSharedFolder()
    {
        var dialog = new Microsoft.Win32.OpenFolderDialog
        {
            Title = "Choose shared folder accessible to your paired phone",
            InitialDirectory = _engine.SharedFolderPath,
        };
        if (dialog.ShowDialog() == true && !string.IsNullOrWhiteSpace(dialog.FolderName))
        {
            _engine.SharedFolderPath = dialog.FolderName;
            PropertyChanged?.Invoke(this, new PropertyChangedEventArgs(nameof(SharedFolderPath)));
            PropertyChanged?.Invoke(this, new PropertyChangedEventArgs(nameof(ReceivedFolderPath)));
            RefreshMessage = $"Shared folder set to {dialog.FolderName}";
        }
    }

    private void OpenReceivedFolder()
    {
        try
        {
            var dir = _engine.ReceivedFolderPath;
            System.IO.Directory.CreateDirectory(dir);
            System.Diagnostics.Process.Start(new System.Diagnostics.ProcessStartInfo("explorer.exe", dir)
            {
                UseShellExecute = true,
            });
        }
        catch (Exception ex)
        {
            RefreshMessage = $"Could not open folder: {ex.Message}";
        }
    }

    private async Task CopyTextWithFeedbackAsync(string value, bool isPin)
    {
        if (string.IsNullOrWhiteSpace(value)) return;
        try
        {
            System.Windows.Clipboard.SetText(value);
            if (isPin) CopyPinLabel = "Copied ✓"; else CopyFingerprintLabel = "Copied ✓";
            await Task.Delay(1800);
        }
        catch
        {
            // Ignore transient clipboard lock.
        }
        finally
        {
            if (isPin) CopyPinLabel = "Copy PIN"; else CopyFingerprintLabel = "Copy fingerprint";
        }
    }

    private async Task CopyFirewallRuleAsync()
    {
        const string cmd =
            "New-NetFirewallRule -DisplayName 'PC Connect TCP' -Direction Inbound -Protocol TCP -LocalPort 48251,48252,48255 -Action Allow; " +
            "New-NetFirewallRule -DisplayName 'PC Connect Discovery UDP' -Direction Inbound -Protocol UDP -LocalPort 48250,48254 -Action Allow";
        try
        {
            System.Windows.Clipboard.SetText(cmd);
            CopyFirewallLabel = "Copied ✓";
            RefreshMessage = "Copied PowerShell firewall command. Run in Admin PowerShell if phone cannot discover PC.";
            await Task.Delay(2000);
        }
        catch
        {
            // Ignore transient clipboard lock.
        }
        finally
        {
            CopyFirewallLabel = "Copy firewall command";
        }
    }

    private async Task AllowFirewallAsync()
    {
        const string script =
            "New-NetFirewallRule -DisplayName 'PC Connect TCP' -Direction Inbound -Protocol TCP -LocalPort 48251,48252,48255 -Action Allow -ErrorAction SilentlyContinue; " +
            "New-NetFirewallRule -DisplayName 'PC Connect Discovery UDP' -Direction Inbound -Protocol UDP -LocalPort 48250,48254 -Action Allow -ErrorAction SilentlyContinue";
        try
        {
            var psi = new System.Diagnostics.ProcessStartInfo("powershell.exe")
            {
                Arguments = $"-NoProfile -ExecutionPolicy Bypass -Command \"{script}\"",
                UseShellExecute = true,
                Verb = "runas",
                WindowStyle = System.Diagnostics.ProcessWindowStyle.Hidden,
            };
            using var proc = System.Diagnostics.Process.Start(psi);
            if (proc is not null)
            {
                await proc.WaitForExitAsync();
                if (proc.ExitCode == 0)
                {
                    RefreshMessage = "Windows Firewall rules added for PC Connect (TCP 48251,48252,48255 / UDP 48250,48254).";
                    PublishNotification("Firewall Ready", RefreshMessage, isError: false);
                }
                else
                {
                    RefreshMessage = $"Firewall update exited with code {proc.ExitCode}.";
                }
            }
        }
        catch
        {
            RefreshMessage = "Administrator permission was cancelled or unavailable. You can copy and run the PowerShell command manually.";
        }
    }

    private void HandleDecision(string? requestId, RequestDecision decision)
    {
        if (string.IsNullOrWhiteSpace(requestId)) return;
        _ = _engine.DecideAsync(requestId, decision);
    }

    private async Task RefreshStatusAsync()
    {
        if (IsRefreshing) return;

        IsRefreshing = true;
        RefreshMessage = "Checking host status…";
        try
        {
            var snapshot = await _engine.GetSnapshotAsync();
            HostStatus = snapshot.Status;
            HostStatusBadge = $"HOST {snapshot.Status.ToUpperInvariant()}";
            HostDetail = snapshot.Detail;
            LastChecked = snapshot.CheckedAt.ToLocalTime().ToString("g");
            RefreshMessage = snapshot.IsAvailable ? "Listeners active." : "Host is offline.";
        }
        catch (Exception ex)
        {
            RefreshMessage = $"Status check failed: {ex.Message}";
        }
        finally
        {
            IsRefreshing = false;
        }
    }

    private void OnEngineStateChanged(object? sender, HostStateChangedEventArgs e)
    {
        if (_dispatcher is not null && !_dispatcher.CheckAccess())
        {
            _dispatcher.BeginInvoke(() => ApplyEngineState(e));
        }
        else
        {
            ApplyEngineState(e);
        }
    }

    private void ApplyEngineState(HostStateChangedEventArgs state)
    {
        IsHostRunning = state.IsRunning;
        HostStatus = state.Status;
        HostStatusBadge = $"HOST {state.Status.ToUpperInvariant()}";
        HostDetail = state.Detail;
        PairingPin = state.PairingPin;
        CertFingerprint = state.CertFingerprint;
        LocalAddresses = state.LocalIpAddresses.Count > 0
            ? string.Join(", ", state.LocalIpAddresses)
            : "127.0.0.1 (no LAN adapter)";
        BluetoothStatus = state.BluetoothStatus;
        LastChecked = DateTimeOffset.Now.ToLocalTime().ToString("g");

        HasActiveSession = state.ActiveSession is not null;
        ActiveSessionSummary = state.ActiveSession is null
            ? "No active remote session."
            : $"Connected: {state.ActiveSession.DeviceName} ({state.ActiveSession.RemoteEndpoint}) since {state.ActiveSession.ConnectedAt.ToLocalTime():t}";

        PairedDevices.Clear();
        foreach (var d in state.PairedDevices)
        {
            PairedDevices.Add(new PairedDeviceItem
            {
                DeviceId = d.DeviceId,
                DeviceName = d.DeviceName,
                PairedAtDisplay = $"Paired {d.PairedAtUtc.ToLocalTime():g}",
            });
        }

        PendingRequests.Clear();
        foreach (var r in state.PendingRequests)
        {
            PendingRequests.Add(new PendingRequestItem
            {
                RequestId = r.RequestId,
                Kind = r.Kind,
                DeviceName = r.DeviceName,
                RemoteEndpoint = r.RemoteEndpoint,
                Summary = $"{r.Kind} request from {r.DeviceName} ({r.RemoteEndpoint})",
            });
            if (_notifiedRequestIds.Add(r.RequestId))
            {
                PublishNotification($"{r.Kind} Request", $"{r.DeviceName} ({r.RemoteEndpoint}) is waiting for Accept.", isError: false);
            }
        }

        if (state.ActiveSession is not null && state.ActiveSession.DeviceName != _lastActiveDeviceName)
        {
            _lastActiveDeviceName = state.ActiveSession.DeviceName;
            PublishNotification("Phone Connected", $"{state.ActiveSession.DeviceName} ({state.ActiveSession.RemoteEndpoint}) is now active.", isError: false);
        }
        else if (state.ActiveSession is null && _lastActiveDeviceName is not null)
        {
            var endedName = _lastActiveDeviceName;
            _lastActiveDeviceName = null;
            PublishNotification("Session Ended", $"{endedName} disconnected.", isError: false);
        }

        if (_lastPairedCount >= 0 && state.PairedDevices.Count > _lastPairedCount)
        {
            var newest = state.PairedDevices.LastOrDefault();
            if (newest is not null)
            {
                PublishNotification("New Device Verified", $"{newest.DeviceName} saved for 1-tap reconnect.", isError: false);
            }
        }
        _lastPairedCount = state.PairedDevices.Count;

        PropertyChanged?.Invoke(this, new PropertyChangedEventArgs(nameof(PairedDeviceCount)));
        PropertyChanged?.Invoke(this, new PropertyChangedEventArgs(nameof(PendingRequestCount)));
        PropertyChanged?.Invoke(this, new PropertyChangedEventArgs(nameof(HasNoPairedDevices)));
        PropertyChanged?.Invoke(this, new PropertyChangedEventArgs(nameof(HasNoPendingRequests)));
        PropertyChanged?.Invoke(this, new PropertyChangedEventArgs(nameof(SecureTransportStatus)));
    }

    private bool SetProperty<T>(ref T field, T value, [CallerMemberName] string? propertyName = null)
    {
        if (EqualityComparer<T>.Default.Equals(field, value))
        {
            return false;
        }

        field = value;
        PropertyChanged?.Invoke(this, new PropertyChangedEventArgs(propertyName));
        return true;
    }
}
