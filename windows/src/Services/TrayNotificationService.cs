using System.Drawing;
using System.Windows.Forms;

namespace PcConnect.WindowsHost.Services;

/// <summary>Manages the Windows system tray icon, context menu, and balloon toast notifications.</summary>
public sealed class TrayNotificationService : IDisposable
{
    private readonly NotifyIcon _notifyIcon;
    private bool _disposed;

    public TrayNotificationService(
        Action onOpenRequested,
        Action onOpenPhoneViewer,
        Action onExitRequested)
    {
        Icon? appIcon = null;
        try
        {
            var streamInfo = System.Windows.Application.GetResourceStream(
                new Uri("pack://application:,,,/Assets/PcConnectLogo.ico"));
            if (streamInfo?.Stream is not null)
            {
                appIcon = new Icon(streamInfo.Stream);
            }
        }
        catch
        {
            appIcon = null;
        }

        if (appIcon is null)
        {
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
        }

        var menu = new ContextMenuStrip();
        menu.Items.Add("Open PC Connect", null, (_, _) => onOpenRequested());
        menu.Items.Add("Phone on PC (Reverse)", null, (_, _) => onOpenPhoneViewer());
        menu.Items.Add(new ToolStripSeparator());
        menu.Items.Add("Exit PC Connect", null, (_, _) => onExitRequested());

        _notifyIcon = new NotifyIcon
        {
            Icon = appIcon ?? SystemIcons.Application,
            Text = "PC Connect — Windows Host",
            ContextMenuStrip = menu,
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
