using System.IO;
using Windows.Devices.Bluetooth;
using Windows.Devices.Bluetooth.Rfcomm;
using Windows.Networking.Sockets;

namespace PcConnect.WindowsHost.Services;

/// <summary>
/// Advertises a Windows Classic Bluetooth RFCOMM SPP service so paired Android devices
/// can connect for control, clipboard, file saving, and low-FPS preview without Wi-Fi.
/// </summary>
public sealed class BluetoothRfcommHostService : IDisposable
{
    public static readonly Guid ServiceUuid = Guid.Parse("7A4C8E12-4F9B-4C7A-9E3A-1F2D8B6C5A01");

    private RfcommServiceProvider? _provider;
    private StreamSocketListener? _listener;
    private Func<Stream, Stream, string, Task>? _onClientConnected;
    private bool _running;

    public string StatusSummary { get; private set; } = "Bluetooth standby";

    public async Task<(bool Started, string Status)> StartAsync(Func<Stream, Stream, string, Task> onClientConnected)
    {
        Stop();
        _onClientConnected = onClientConnected;

        try
        {
            var adapter = await BluetoothAdapter.GetDefaultAsync();
            if (adapter is null || !adapter.IsClassicSupported)
            {
                StatusSummary = "Bluetooth Classic adapter not found on this PC";
                return (false, StatusSummary);
            }

            var serviceId = RfcommServiceId.FromUuid(ServiceUuid);
            _provider = await RfcommServiceProvider.CreateAsync(serviceId);
            _listener = new StreamSocketListener();
            _listener.ConnectionReceived += OnConnectionReceived;

            await _listener.BindServiceNameAsync(
                _provider.ServiceId.AsString(),
                SocketProtectionLevel.BluetoothEncryptionWithAuthentication);

            _provider.StartAdvertising(_listener, true);
            _running = true;
            StatusSummary = "Bluetooth RFCOMM active (ready for paired phones)";
            return (true, StatusSummary);
        }
        catch (Exception ex)
        {
            Stop();
            StatusSummary = $"Bluetooth off or unavailable ({ex.Message})";
            return (false, StatusSummary);
        }
    }

    public void Stop()
    {
        _running = false;
        try { _provider?.StopAdvertising(); } catch { }
        _provider = null;

        if (_listener is not null)
        {
            _listener.ConnectionReceived -= OnConnectionReceived;
            try { _listener.Dispose(); } catch { }
            _listener = null;
        }

        StatusSummary = "Bluetooth offline";
    }

    private void OnConnectionReceived(StreamSocketListener sender, StreamSocketListenerConnectionReceivedEventArgs args)
    {
        if (!_running || _onClientConnected is null)
        {
            try { args.Socket.Dispose(); } catch { }
            return;
        }

        var socket = args.Socket;
        var remoteLabel = $"BT:{socket.Information.RemoteAddress?.DisplayName ?? "device"}";
        _ = Task.Run(async () =>
        {
            try
            {
                using (socket)
                using (var readStream = socket.InputStream.AsStreamForRead())
                using (var writeStream = socket.OutputStream.AsStreamForWrite())
                {
                    await _onClientConnected(readStream, writeStream, remoteLabel).ConfigureAwait(false);
                }
            }
            catch
            {
                // Bluetooth client disconnected.
            }
        });
    }

    public void Dispose() => Stop();
}
