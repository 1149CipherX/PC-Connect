using System.Drawing;
using System.Windows.Forms;

namespace PcConnect.WindowsHost.Services;

/// <summary>Manages the Windows system tray icon and balloon toast notifications.</summary>
public sealed class TrayNotificationService : IDisposable
{
    private readonly NotifyIcon _notifyIcon;
    private bool _disposed;

    public TrayNotificationService(Action onOpenRequested)
    {
        Icon? appIcon = null;
        try
        {
            var exePath = Environment.ProcessPath;
            if (!string.IsNullOrWhiteSpace(exePath))
            {
                appIcon = Icon.ExtractAssociatedIcon(exePath);
            }
        }
        catch
        {
            appIcon = null;
        }

        _notifyIcon = new NotifyIcon
        {
            Icon = appIcon ?? SystemIcons.Application,
            Text = "PC Connect — Windows Host",
            Visible = true,
        };
        _notifyIcon.DoubleClick += (_, _) => onOpenRequested();
    }

    public void ShowBalloon(string title, string message, bool isError = false)
    {
        if (_disposed) return;
        try
        {
            _notifyIcon.BalloonTipIcon = isError ? ToolTipIcon.Warning : ToolTipIcon.Info;
            _notifyIcon.BalloonTipTitle = title;
            _notifyIcon.BalloonTipText = message;
            _notifyIcon.ShowBalloonTip(3500);
        }
        catch
        {
            // Ignore tray notification errors in headless/sandbox environments.
        }
    }

    public void Dispose()
    {
        if (_disposed) return;
        _disposed = true;
        _notifyIcon.Visible = false;
        _notifyIcon.Dispose();
    }
}
