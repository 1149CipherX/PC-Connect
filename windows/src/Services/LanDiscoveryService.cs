using System.Net;
using System.Net.Sockets;
using System.Text;
using System.Text.Json;
using PcConnect.WindowsHost.Protocol;

namespace PcConnect.WindowsHost.Services;

/// <summary>
/// Responds to LAN UDP discovery probes while the Windows host is explicitly running.
/// </summary>
public sealed class LanDiscoveryService : IDisposable
{
    private readonly int _discoveryPort;
    private readonly int _controlPort;
    private readonly int _mediaPort;
    private readonly string _hostId;
    private readonly string _hostName;
    private readonly string _certSha256;
    private UdpClient? _udpClient;
    private CancellationTokenSource? _cts;
    private Task? _listenTask;

    public LanDiscoveryService(
        int discoveryPort,
        int controlPort,
        int mediaPort,
        string hostId,
        string hostName,
        string certSha256)
    {
        _discoveryPort = discoveryPort;
        _controlPort = controlPort;
        _mediaPort = mediaPort;
        _hostId = hostId;
        _hostName = hostName;
        _certSha256 = certSha256;
    }

    public void Start()
    {
        if (_cts is not null)
        {
            return;
        }

        _cts = new CancellationTokenSource();
        _udpClient = new UdpClient(AddressFamily.InterNetwork);
        _udpClient.Client.SetSocketOption(SocketOptionLevel.Socket, SocketOptionName.ReuseAddress, true);
        _udpClient.Client.Bind(new IPEndPoint(IPAddress.Any, _discoveryPort));
        _udpClient.EnableBroadcast = true;
        _listenTask = Task.Run(() => ListenLoopAsync(_cts.Token));
    }

    public void Stop()
    {
        _cts?.Cancel();
        try { _udpClient?.Close(); } catch { }
        try { _udpClient?.Dispose(); } catch { }
        _udpClient = null;
        _cts?.Dispose();
        _cts = null;
        _listenTask = null;
    }

    private async Task ListenLoopAsync(CancellationToken cancellationToken)
    {
        var announcement = new DiscoveryAnnouncement(
            Type: "PC_CONNECT_HOST",
            Version: ProtocolConstants.ProtocolVersion,
            HostId: _hostId,
            HostName: _hostName,
            ControlPort: _controlPort,
            MediaPort: _mediaPort,
            CertSha256: _certSha256);
        var responseBytes = JsonSerializer.SerializeToUtf8Bytes(announcement, ProtocolConstants.JsonOptions);

        while (!cancellationToken.IsCancellationRequested && _udpClient is not null)
        {
            try
            {
                var received = await _udpClient.ReceiveAsync(cancellationToken).ConfigureAwait(false);
                if (received.Buffer.Length == 0 || received.Buffer.Length > 2048)
                {
                    continue;
                }

                var probe = JsonSerializer.Deserialize<DiscoveryProbe>(received.Buffer, ProtocolConstants.JsonOptions);
                if (probe is null || !string.Equals(probe.Type, "PC_CONNECT_DISCOVER", StringComparison.Ordinal))
                {
                    continue;
                }

                await _udpClient.SendAsync(responseBytes, received.RemoteEndPoint, cancellationToken)
                    .ConfigureAwait(false);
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
                // Ignore malformed probes on the LAN.
            }
        }
    }

    public void Dispose() => Stop();
}
