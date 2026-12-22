using System.ComponentModel;
using System.Windows;
using PcConnect.WindowsHost.Services;
using PcConnect.WindowsHost.ViewModels;

namespace PcConnect.WindowsHost;

public partial class MainWindow : Window
{
    private readonly PcConnectHostEngine _engine;
    private readonly TrayNotificationService _tray;
    private readonly DashboardViewModel _viewModel;
    private PhoneViewerWindow? _phoneViewer;
    private bool _forceExit;

    public MainWindow()
    {
        InitializeComponent();
        var app = System.Windows.Application.Current as App;
        _engine = new PcConnectHostEngine();
        _tray = new TrayNotificationService(
            onOpenRequested: () => Dispatcher.BeginInvoke(() =>
            {
                Show();
                if (WindowState == WindowState.Minimized)
                {
                    WindowState = WindowState.Normal;
                }
                Activate();
            }),
            onOpenPhoneViewer: () => Dispatcher.BeginInvoke(OpenPhoneViewer),
            onExitRequested: () => Dispatcher.BeginInvoke(() =>
            {
                _forceExit = true;
                Close();
            }));

        _viewModel = new DashboardViewModel(
            _engine,
            onThemeChanged: (style, isDark) => app?.ApplyTheme(style, isDark),
            onNotify: (title, body, isError) => _tray.ShowBalloon(title, body, isError),
            onOpenPhoneViewer: OpenPhoneViewer,
            onShutdownRequested: () => Dispatcher.BeginInvoke(() =>
            {
                _forceExit = true;
                Close();
            }));
        DataContext = _viewModel;
    }

    private void OpenPhoneViewer()
    {
        if (_phoneViewer is not null && _phoneViewer.IsVisible)
        {
            _phoneViewer.Activate();
            return;
        }
        _phoneViewer = new PhoneViewerWindow(() => _viewModel.ConfirmOnLeave) { Owner = this };
        _phoneViewer.Closed += (_, _) => _phoneViewer = null;
        _phoneViewer.Show();
    }

    protected override void OnClosing(CancelEventArgs e)
    {
        if (!_forceExit)
        {
            if (_viewModel.MinimizeToTrayOnClose)
            {
                e.Cancel = true;
                Hide();
                _tray.ShowBalloon("PC Connect minimized to tray", "Host stays ready in the system tray. Right-click icon to Exit.");
                return;
            }

            if (_viewModel.HasActiveSession && _viewModel.ConfirmOnLeave)
            {
                var choice = System.Windows.MessageBox.Show(
                    "An active remote session is running.\n\n• Yes = Leave & exit PC Connect\n• No = Stay connected in system tray\n• Cancel = Keep window open",
                    "Leave or Stay — PC Connect",
                    MessageBoxButton.YesNoCancel,
                    MessageBoxImage.Question,
                    MessageBoxResult.Cancel);
                if (choice == MessageBoxResult.Cancel)
                {
                    e.Cancel = true;
                    return;
                }
                if (choice == MessageBoxResult.No)
                {
                    e.Cancel = true;
                    Hide();
                    _tray.ShowBalloon("Staying connected in tray", "Double-click the PC Connect tray icon to reopen.");
                    return;
                }
            }
        }

        base.OnClosing(e);
    }

    protected override void OnClosed(EventArgs e)
    {
        _viewModel.Cleanup();
        _phoneViewer?.Close();
        _tray.Dispose();
        _engine.Dispose();
        base.OnClosed(e);
    }
}
