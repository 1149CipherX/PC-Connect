using System.IO;
using System.Windows;
using System.Windows.Controls;
using System.Windows.Input;
using System.Windows.Media;
using System.Windows.Media.Imaging;
using PcConnect.WindowsHost.Services;

namespace PcConnect.WindowsHost;

public partial class PhoneViewerWindow : Window
{
    private readonly PhoneViewerService _viewer = new();
    private System.Windows.Point? _pressPoint;
    private BitmapImage? _latestBitmap;
    private string? _selectedPhoneId;
    private bool _videoPaused;
    private int _maxWidth = 720;
    private int _jpegQuality = 62;
    private int _targetFps = 12;

    public PhoneViewerWindow()
    {
        InitializeComponent();
        _viewer.FrameReceived += OnFrameReceived;
        _viewer.StatusChanged += OnStatusChanged;
        _viewer.ClipboardReceived += OnClipboardReceived;
        _viewer.TelemetryUpdated += OnTelemetryUpdated;
        _viewer.ControlStatusUpdated += OnControlStatusUpdated;
        _viewer.SavedPhonesChanged += () => Dispatcher.BeginInvoke(RefreshSavedPhonesUi);

        RefreshSavedPhonesUi();
    }

    private void RefreshSavedPhonesUi()
    {
        var saved = _viewer.GetSavedPhones();
        SavedPhonesList.ItemsSource = saved;
        SavedPhonesCountText.Text = saved.Count.ToString();
        NoSavedPhonesText.Visibility = saved.Count == 0 ? Visibility.Visible : Visibility.Collapsed;
        UpdatePinHintForCurrentIp();
    }

    private void UpdatePinHintForCurrentIp()
    {
        var saved = _viewer.FindSavedPhone(_selectedPhoneId, PhoneIpBox.Text.Trim());
        var verified = saved?.IsVerified == true;
        PinFieldLabel.Text = verified ? "PIN (VERIFIED ✓ OPTIONAL)" : "6-DIGIT PIN";
        ConnectButton.Content = verified ? "Connect (Verified)" : "Connect";
    }

    private void OnFrameReceived(BitmapImage bmp, int fps, int width)
    {
        Dispatcher.BeginInvoke(() =>
        {
            _latestBitmap = bmp;
            PhoneScreenImage.Source = bmp;
            PlaceholderText.Visibility = Visibility.Collapsed;
            var latText = _viewer.LatencyMs.HasValue ? $" · {_viewer.LatencyMs}ms" : string.Empty;
            StreamStatsText.Text = $"{bmp.PixelWidth}×{bmp.PixelHeight} · {fps} fps{latText}";
        });
    }

    private void OnTelemetryUpdated(int? latencyMs)
    {
        Dispatcher.BeginInvoke(() =>
        {
            if (_latestBitmap is not null && !_videoPaused)
            {
                var latText = latencyMs.HasValue ? $" · {latencyMs}ms" : string.Empty;
                StreamStatsText.Text = $"{_latestBitmap.PixelWidth}×{_latestBitmap.PixelHeight} · {_viewer.CurrentFps} fps{latText}";
            }
        });
    }

    private void OnStatusChanged(string message, bool isConnected)
    {
        Dispatcher.BeginInvoke(() =>
        {
            StatusText.Text = message;
            StatusDot.Fill = (System.Windows.Media.Brush)FindResource(isConnected ? "OnlineDot" : "StatusDot");
            VerifyBadgeBorder.Visibility = isConnected ? Visibility.Visible : Visibility.Collapsed;
            if (isConnected)
            {
                VerifyBadgeText.Text = _viewer.ActivePhoneVerified ? "Verified ✓" : "Connected";
                TouchWarningBanner.Visibility = _viewer.AccessibilityReady ? Visibility.Collapsed : Visibility.Visible;
            }
            else
            {
                _latestBitmap = null;
                _videoPaused = false;
                PauseVideoButton.Content = "Pause Video";
                TouchWarningBanner.Visibility = Visibility.Collapsed;
                PlaceholderText.Visibility = Visibility.Visible;
                PhoneScreenImage.Source = null;
                StreamStatsText.Text = "0 fps";
            }
        });
    }

    private void OnControlStatusUpdated(string reason, bool accessibilityReady)
    {
        Dispatcher.BeginInvoke(() =>
        {
            TouchWarningBanner.Visibility = (_viewer.IsConnected && !accessibilityReady) ? Visibility.Visible : Visibility.Collapsed;
            if (!string.IsNullOrWhiteSpace(reason))
            {
                TouchWarningText.Text = reason;
            }
        });
    }

    private void OnClipboardReceived(string text)
    {
        Dispatcher.BeginInvoke(() =>
        {
            try
            {
                System.Windows.Clipboard.SetText(text);
            }
            catch
            {
            }
        });
    }

    private async void ScanPhones_Click(object sender, RoutedEventArgs e)
    {
        StatusText.Text = "Scanning Wi-Fi for Android phones sharing screen…";
        var phones = await _viewer.DiscoverPhonesAsync();
        DiscoveredPhonesList.ItemsSource = phones;
        if (phones.Count == 0)
        {
            StatusText.Text = "No phones responded. Confirm 'Share Phone to PC' is active on the same Wi-Fi.";
            return;
        }

        var firstVerified = phones.FirstOrDefault(p => p.IsVerified);
        var chosen = firstVerified ?? phones[0];
        _selectedPhoneId = chosen.PhoneId;
        PhoneIpBox.Text = chosen.IpAddress;
        UpdatePinHintForCurrentIp();
        StatusText.Text = $"Found {phones.Count} Android phone{(phones.Count == 1 ? "" : "s")}. {(chosen.IsVerified ? "Verified ✓ phone ready for 1-click connect." : "Select one and enter its 6-digit PIN.")}";
    }

    private void DiscoveredPhonesList_SelectionChanged(object sender, SelectionChangedEventArgs e)
    {
        if (DiscoveredPhonesList.SelectedItem is DiscoveredPhoneItem phone)
        {
            _selectedPhoneId = phone.PhoneId;
            PhoneIpBox.Text = phone.IpAddress;
            UpdatePinHintForCurrentIp();
        }
    }

    private void PhoneIpBox_TextChanged(object sender, TextChangedEventArgs e)
    {
        _selectedPhoneId = null;
        UpdatePinHintForCurrentIp();
    }

    private async void QuickConnectSaved_Click(object sender, RoutedEventArgs e)
    {
        if (sender is System.Windows.Controls.Button { Tag: SavedPhoneRecord record })
        {
            _selectedPhoneId = record.PhoneId;
            PhoneIpBox.Text = record.IpAddress;
            UpdatePinHintForCurrentIp();
            await _viewer.ConnectAsync(record.IpAddress, record.Port, PhonePinBox.Text, record.PhoneId);
        }
    }

    private void UnpairSaved_Click(object sender, RoutedEventArgs e)
    {
        if (sender is System.Windows.Controls.Button { Tag: SavedPhoneRecord record })
        {
            _viewer.UnpairSavedPhone(record.PhoneId);
        }
    }

    private void RemoveSaved_Click(object sender, RoutedEventArgs e)
    {
        if (sender is System.Windows.Controls.Button { Tag: SavedPhoneRecord record })
        {
            _viewer.RemoveSavedPhone(record.PhoneId);
        }
    }

    private async void ConnectPhone_Click(object sender, RoutedEventArgs e)
    {
        await _viewer.ConnectAsync(PhoneIpBox.Text, PhoneViewerService.PhoneTcpPort, PhonePinBox.Text, _selectedPhoneId);
    }

    private void DisconnectPhone_Click(object sender, RoutedEventArgs e) => _viewer.Disconnect();

    private void PhoneScreenImage_MouseLeftButtonDown(object sender, MouseButtonEventArgs e)
    {
        PhoneScreenImage.Focus();
        _pressPoint = e.GetPosition(PhoneScreenImage);
        PhoneScreenImage.CaptureMouse();
    }

    private void PhoneScreenImage_MouseLeftButtonUp(object sender, MouseButtonEventArgs e)
    {
        if (PhoneScreenImage.IsMouseCaptured) PhoneScreenImage.ReleaseMouseCapture();
        if (_pressPoint is null || PhoneScreenImage.ActualWidth <= 1 || PhoneScreenImage.ActualHeight <= 1) return;

        var start = _pressPoint.Value;
        var end = e.GetPosition(PhoneScreenImage);
        _pressPoint = null;

        var x1 = Math.Clamp(start.X / PhoneScreenImage.ActualWidth, 0.0, 1.0);
        var y1 = Math.Clamp(start.Y / PhoneScreenImage.ActualHeight, 0.0, 1.0);
        var x2 = Math.Clamp(end.X / PhoneScreenImage.ActualWidth, 0.0, 1.0);
        var y2 = Math.Clamp(end.Y / PhoneScreenImage.ActualHeight, 0.0, 1.0);

        var dist = (end - start).Length;
        if (dist < 14.0)
        {
            _viewer.SendTap(x1, y1);
        }
        else
        {
            _viewer.SendSwipe(x1, y1, x2, y2, 240);
        }
    }

    private void PhoneScreenImage_MouseWheel(object sender, MouseWheelEventArgs e) =>
        _viewer.SendScroll(e.Delta);

    private void Window_PreviewTextInput(object sender, TextCompositionEventArgs e)
    {
        if (!_viewer.IsConnected) return;
        if (PhoneIpBox.IsKeyboardFocused || PhonePinBox.IsKeyboardFocused || PhoneInputBox.IsKeyboardFocused) return;
        if (!string.IsNullOrEmpty(e.Text) && !char.IsControl(e.Text[0]))
        {
            _viewer.SendText(e.Text);
            e.Handled = true;
        }
    }

    private void Window_PreviewKeyDown(object sender, System.Windows.Input.KeyEventArgs e)
    {
        if (!_viewer.IsConnected) return;
        if (PhoneIpBox.IsKeyboardFocused || PhonePinBox.IsKeyboardFocused || PhoneInputBox.IsKeyboardFocused) return;

        switch (e.Key)
        {
            case Key.Back:
                _viewer.SendKey("backspace");
                e.Handled = true;
                break;
            case Key.Enter:
                _viewer.SendKey("enter");
                e.Handled = true;
                break;
            case Key.Escape:
                _viewer.SendGlobalAction("back");
                e.Handled = true;
                break;
            case Key.Home:
                _viewer.SendGlobalAction("home");
                e.Handled = true;
                break;
            case Key.Up:
                _viewer.SendScroll(240);
                e.Handled = true;
                break;
            case Key.Down:
                _viewer.SendScroll(-240);
                e.Handled = true;
                break;
            case Key.Left:
                _viewer.SendSwipe(0.2, 0.5, 0.85, 0.5, 220);
                e.Handled = true;
                break;
            case Key.Right:
                _viewer.SendSwipe(0.85, 0.5, 0.2, 0.5, 220);
                e.Handled = true;
                break;
            case Key.A when Keyboard.Modifiers.HasFlag(ModifierKeys.Control):
                _viewer.SendKey("select_all");
                e.Handled = true;
                break;
            case Key.V when Keyboard.Modifiers.HasFlag(ModifierKeys.Control):
                SendClipboard_Click(sender, e);
                _viewer.SendKey("paste");
                e.Handled = true;
                break;
        }
    }

    private void NavBack_Click(object sender, RoutedEventArgs e) => _viewer.SendGlobalAction("back");
    private void NavHome_Click(object sender, RoutedEventArgs e) => _viewer.SendGlobalAction("home");
    private void NavRecents_Click(object sender, RoutedEventArgs e) => _viewer.SendGlobalAction("recents");
    private void NavNotifications_Click(object sender, RoutedEventArgs e) => _viewer.SendGlobalAction("notifications");
    private void NavQuickSettings_Click(object sender, RoutedEventArgs e) => _viewer.SendGlobalAction("quick_settings");
    private void NavLock_Click(object sender, RoutedEventArgs e) => _viewer.SendGlobalAction("lock");
    private void NavPower_Click(object sender, RoutedEventArgs e) => _viewer.SendGlobalAction("power");
    private void NavScreenshot_Click(object sender, RoutedEventArgs e) => _viewer.SendGlobalAction("screenshot");
    private void VolUp_Click(object sender, RoutedEventArgs e) => _viewer.SendVolume("up");
    private void VolDown_Click(object sender, RoutedEventArgs e) => _viewer.SendVolume("down");
    private void VolMute_Click(object sender, RoutedEventArgs e) => _viewer.SendVolume("mute");
    private void MediaPrev_Click(object sender, RoutedEventArgs e) => _viewer.SendMediaAction("prev");
    private void MediaPlayPause_Click(object sender, RoutedEventArgs e) => _viewer.SendMediaAction("play_pause");
    private void MediaNext_Click(object sender, RoutedEventArgs e) => _viewer.SendMediaAction("next");
    private void ScrollUp_Click(object sender, RoutedEventArgs e) => _viewer.SendScroll(240);
    private void ScrollDown_Click(object sender, RoutedEventArgs e) => _viewer.SendScroll(-240);
    private void KeyBackspace_Click(object sender, RoutedEventArgs e) => _viewer.SendKey("backspace");
    private void KeyEnter_Click(object sender, RoutedEventArgs e) => _viewer.SendKey("enter");
    private void KeySelectAll_Click(object sender, RoutedEventArgs e) => _viewer.SendKey("select_all");
    private void KeyPaste_Click(object sender, RoutedEventArgs e) => _viewer.SendKey("paste");

    private void SendText_Click(object sender, RoutedEventArgs e)
    {
        if (string.IsNullOrEmpty(PhoneInputBox.Text)) return;
        _viewer.SendText(PhoneInputBox.Text);
        PhoneInputBox.Text = string.Empty;
    }

    private void SendClipboard_Click(object sender, RoutedEventArgs e)
    {
        try
        {
            if (System.Windows.Clipboard.ContainsText())
            {
                _viewer.SendClipboard(System.Windows.Clipboard.GetText());
            }
        }
        catch
        {
        }
    }

    private void TogglePauseVideo_Click(object sender, RoutedEventArgs e)
    {
        _videoPaused = !_videoPaused;
        PauseVideoButton.Content = _videoPaused ? "Resume Video" : "Pause Video";
        _viewer.SendStreamPrefs(_maxWidth, _jpegQuality, _targetFps, !_videoPaused);
        if (_videoPaused)
        {
            StreamStatsText.Text = "Video paused (Control-Only)";
        }
    }

    private void QualityBattery_Click(object sender, RoutedEventArgs e)
    {
        _maxWidth = 480; _jpegQuality = 45; _targetFps = 6;
        _viewer.SendStreamPrefs(_maxWidth, _jpegQuality, _targetFps, !_videoPaused);
    }

    private void QualityBalanced_Click(object sender, RoutedEventArgs e)
    {
        _maxWidth = 720; _jpegQuality = 62; _targetFps = 12;
        _viewer.SendStreamPrefs(_maxWidth, _jpegQuality, _targetFps, !_videoPaused);
    }

    private void QualitySharp_Click(object sender, RoutedEventArgs e)
    {
        _maxWidth = 900; _jpegQuality = 78; _targetFps = 18;
        _viewer.SendStreamPrefs(_maxWidth, _jpegQuality, _targetFps, !_videoPaused);
    }

    private void ToggleTopmost_Click(object sender, RoutedEventArgs e)
    {
        Topmost = !Topmost;
        PinTopButton.Content = Topmost ? "Pinned ✓" : "Pin Top";
    }

    private void SaveSnapshot_Click(object sender, RoutedEventArgs e)
    {
        var bmp = _latestBitmap;
        if (bmp is null) return;
        try
        {
            var folder = Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.MyPictures), "PC Connect");
            Directory.CreateDirectory(folder);
            var filePath = Path.Combine(folder, $"Phone_{DateTime.Now:yyyyMMdd_HHmmss}.png");
            var encoder = new PngBitmapEncoder();
            encoder.Frames.Add(BitmapFrame.Create(bmp));
            using var fs = File.Create(filePath);
            encoder.Save(fs);
            StatusText.Text = $"Saved screenshot: {filePath}";
        }
        catch (Exception ex)
        {
            StatusText.Text = $"Could not save screenshot: {ex.Message}";
        }
    }

    protected override void OnClosed(EventArgs e)
    {
        _viewer.Dispose();
        base.OnClosed(e);
    }
}
