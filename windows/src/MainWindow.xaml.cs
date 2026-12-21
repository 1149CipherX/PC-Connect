using System.Windows;
using PcConnect.WindowsHost.Services;
using PcConnect.WindowsHost.ViewModels;

namespace PcConnect.WindowsHost;

public partial class MainWindow : Window
{
    private readonly PcConnectHostEngine _engine;
    private readonly TrayNotificationService _tray;
    private PhoneViewerWindow? _phoneViewer;

    public MainWindow()
    {
        InitializeComponent();
        var app = System.Windows.Application.Current as App;
        _engine = new PcConnectHostEngine();
        _tray = new TrayNotificationService(() => Dispatcher.BeginInvoke(() =>
        {
            if (WindowState == WindowState.Minimized)
            {
                WindowState = WindowState.Normal;
            }
            Activate();
        }));
        DataContext = new DashboardViewModel(
            _engine,
            onThemeChanged: (style, isDark) => app?.ApplyTheme(style, isDark),
            onNotify: (title, body, isError) => _tray.ShowBalloon(title, body, isError),
            onOpenPhoneViewer: OpenPhoneViewer);
    }

    private void OpenPhoneViewer()
    {
        if (_phoneViewer is not null && _phoneViewer.IsVisible)
        {
            _phoneViewer.Activate();
            return;
        }
        _phoneViewer = new PhoneViewerWindow { Owner = this };
        _phoneViewer.Closed += (_, _) => _phoneViewer = null;
        _phoneViewer.Show();
    }

    protected override void OnClosed(EventArgs e)
    {
        _phoneViewer?.Close();
        _tray.Dispose();
        _engine.Dispose();
        base.OnClosed(e);
    }
}
