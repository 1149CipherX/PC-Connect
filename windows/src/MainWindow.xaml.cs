using System.Windows;
using PcConnect.WindowsHost.Services;
using PcConnect.WindowsHost.ViewModels;

namespace PcConnect.WindowsHost;

public partial class MainWindow : Window
{
    private readonly PcConnectHostEngine _engine;

    public MainWindow()
    {
        InitializeComponent();
        var app = Application.Current as App;
        _engine = new PcConnectHostEngine();
        DataContext = new DashboardViewModel(
            _engine,
            isDark => app?.ApplyTheme(isDark));
    }

    protected override void OnClosed(EventArgs e)
    {
        _engine.Dispose();
        base.OnClosed(e);
    }
}
