using System.IO;
using System.Net;
using System.Net.NetworkInformation;
using System.Net.Sockets;
using System.Security.Cryptography;
using System.Security.Cryptography.X509Certificates;
using System.Text;
using System.Text.Json;

namespace PcConnect.WindowsHost.Security;

public sealed record PairedDeviceRecord(
    string DeviceId,
    string DeviceName,
    string TokenHashSha256,
    DateTimeOffset PairedAtUtc);

/// <summary>
/// Manages persistent TLS host certificate identity, paired device tokens, and rate-limited 6-digit pairing PINs.
/// </summary>
public sealed class HostIdentityStore
{
    private readonly string _storageDir;
    private readonly string _certPath;
    private readonly string _pairedPath;
    private readonly string _hostIdPath;
    private readonly object _gate = new();
    private readonly Dictionary<string, Queue<DateTimeOffset>> _pinFailures = new(StringComparer.Ordinal);
    private string _currentPin = GeneratePin();
    private DateTimeOffset _pinExpiresAtUtc = DateTimeOffset.UtcNow.AddMinutes(10);

    public HostIdentityStore(string? storageDirectory = null)
    {
        _storageDir = storageDirectory ?? Path.Combine(
            Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData),
            "PcConnect");
        Directory.CreateDirectory(_storageDir);
        _certPath = Path.Combine(_storageDir, "host-identity.pfx");
        _pairedPath = Path.Combine(_storageDir, "paired-devices.json");
        _hostIdPath = Path.Combine(_storageDir, "host-id.txt");

        HostId = LoadOrCreateHostId();
        HostName = Environment.MachineName;
        Certificate = LoadOrCreateCertificate();
        CertSha256 = Convert.ToHexString(Certificate.GetCertHash(HashAlgorithmName.SHA256));
    }

    public string HostId { get; }
    public string HostName { get; }
    public X509Certificate2 Certificate { get; }
    public string CertSha256 { get; }

    public string ShortFingerprint => CertSha256.Length >= 16
        ? string.Join(":", Enumerable.Range(0, 8).Select(i => CertSha256.Substring(i * 2, 2)))
        : CertSha256;

    public string GetCurrentPin()
    {
        lock (_gate)
        {
            if (DateTimeOffset.UtcNow >= _pinExpiresAtUtc)
            {
                _currentPin = GeneratePin();
                _pinExpiresAtUtc = DateTimeOffset.UtcNow.AddMinutes(10);
            }
            return _currentPin;
        }
    }

    public string RotatePin()
    {
        lock (_gate)
        {
            _currentPin = GeneratePin();
            _pinExpiresAtUtc = DateTimeOffset.UtcNow.AddMinutes(10);
            _pinFailures.Clear();
            return _currentPin;
        }
    }

    public bool TryVerifyPin(string clientKey, string? pinInput, out string failureReason)
    {
        lock (_gate)
        {
            var now = DateTimeOffset.UtcNow;
            if (!_pinFailures.TryGetValue(clientKey, out var failures))
            {
                failures = new Queue<DateTimeOffset>();
                _pinFailures[clientKey] = failures;
            }

            while (failures.Count > 0 && now - failures.Peek() > TimeSpan.FromMinutes(1))
            {
                failures.Dequeue();
            }

            if (failures.Count >= 5)
            {
                failureReason = "Too many invalid pairing PIN attempts. Wait a minute and try again.";
                return false;
            }

            if (now >= _pinExpiresAtUtc)
            {
                _currentPin = GeneratePin();
                _pinExpiresAtUtc = now.AddMinutes(10);
                failureReason = "Pairing PIN expired. Enter the new PIN shown on the Windows host.";
                return false;
            }

            var candidate = (pinInput ?? string.Empty).Trim();
            var expectedBytes = Encoding.UTF8.GetBytes(_currentPin);
            var candidateBytes = Encoding.UTF8.GetBytes(candidate);
            var match = expectedBytes.Length == candidateBytes.Length &&
                        CryptographicOperations.FixedTimeEquals(expectedBytes, candidateBytes);

            if (!match)
            {
                failures.Enqueue(now);
                failureReason = "Invalid 6-digit pairing PIN.";
                return false;
            }

            failures.Clear();
            failureReason = string.Empty;
            return true;
        }
    }

    public IReadOnlyList<PairedDeviceRecord> GetPairedDevices()
    {
        lock (_gate)
        {
            return LoadPairedListInternal();
        }
    }

    public string RegisterPairedDevice(string deviceId, string deviceName)
    {
        lock (_gate)
        {
            var tokenBytes = RandomNumberGenerator.GetBytes(32);
            var token = Convert.ToBase64String(tokenBytes);
            var tokenHash = HashToken(token);

            var list = LoadPairedListInternal()
                .Where(d => !string.Equals(d.DeviceId, deviceId, StringComparison.Ordinal))
                .ToList();

            list.Add(new PairedDeviceRecord(
                DeviceId: deviceId,
                DeviceName: deviceName,
                TokenHashSha256: tokenHash,
                PairedAtUtc: DateTimeOffset.UtcNow));

            SavePairedListInternal(list);
            return token;
        }
    }

    public bool TryAuthenticateDevice(string? deviceId, string? authToken, out PairedDeviceRecord? device)
    {
        lock (_gate)
        {
            device = null;
            if (string.IsNullOrWhiteSpace(deviceId) || string.IsNullOrWhiteSpace(authToken))
            {
                return false;
            }

            var match = LoadPairedListInternal()
                .FirstOrDefault(d => string.Equals(d.DeviceId, deviceId, StringComparison.Ordinal));
            if (match is null)
            {
                return false;
            }

            var expected = Encoding.ASCII.GetBytes(match.TokenHashSha256);
            var actual = Encoding.ASCII.GetBytes(HashToken(authToken));
            if (expected.Length != actual.Length || !CryptographicOperations.FixedTimeEquals(expected, actual))
            {
                return false;
            }

            device = match;
            return true;
        }
    }

    public bool RevokeDevice(string deviceId)
    {
        lock (_gate)
        {
            var list = LoadPairedListInternal();
            var filtered = list.Where(d => !string.Equals(d.DeviceId, deviceId, StringComparison.Ordinal)).ToList();
            if (filtered.Count == list.Count)
            {
                return false;
            }
            SavePairedListInternal(filtered);
            return true;
        }
    }

    private string LoadOrCreateHostId()
    {
        if (File.Exists(_hostIdPath))
        {
            var existing = File.ReadAllText(_hostIdPath).Trim();
            if (!string.IsNullOrWhiteSpace(existing))
            {
                return existing;
            }
        }

        var id = Guid.NewGuid().ToString("N");
        File.WriteAllText(_hostIdPath, id);
        return id;
    }

    private X509Certificate2 LoadOrCreateCertificate()
    {
        if (File.Exists(_certPath))
        {
            try
            {
                var loaded = new X509Certificate2(
                    _certPath,
                    (string?)null,
                    X509KeyStorageFlags.Exportable);
                if (loaded.NotAfter > DateTime.UtcNow.AddDays(7))
                {
                    return loaded;
                }
                loaded.Dispose();
            }
            catch
            {
                // Regenerate if unreadable or corrupt.
            }
        }

        using var ecdsa = ECDsa.Create(ECCurve.NamedCurves.nistP256);
        var subject = new X500DistinguishedName($"CN=PC Connect Host ({Environment.MachineName})");
        var request = new CertificateRequest(subject, ecdsa, HashAlgorithmName.SHA256);
        request.CertificateExtensions.Add(new X509BasicConstraintsExtension(false, false, 0, true));
        request.CertificateExtensions.Add(new X509KeyUsageExtension(X509KeyUsageFlags.DigitalSignature, true));
        request.CertificateExtensions.Add(new X509EnhancedKeyUsageExtension(
            new OidCollection { new Oid("1.3.6.1.5.5.7.3.1") },
            critical: false));

        var sanBuilder = new SubjectAlternativeNameBuilder();
        sanBuilder.AddDnsName(Environment.MachineName);
        sanBuilder.AddDnsName("localhost");
        sanBuilder.AddIpAddress(IPAddress.Loopback);
        foreach (var ni in NetworkInterface.GetAllNetworkInterfaces())
        {
            if (ni.OperationalStatus != OperationalStatus.Up) continue;
            foreach (var ua in ni.GetIPProperties().UnicastAddresses)
            {
                if (ua.Address.AddressFamily == AddressFamily.InterNetwork)
                {
                    sanBuilder.AddIpAddress(ua.Address);
                }
            }
        }
        request.CertificateExtensions.Add(sanBuilder.Build());

        using var ephemeral = request.CreateSelfSigned(
            DateTimeOffset.UtcNow.AddDays(-1),
            DateTimeOffset.UtcNow.AddYears(3));
        var pfxBytes = ephemeral.Export(X509ContentType.Pfx);
        File.WriteAllBytes(_certPath, pfxBytes);
        return new X509Certificate2(pfxBytes, (string?)null, X509KeyStorageFlags.Exportable);
    }

    private List<PairedDeviceRecord> LoadPairedListInternal()
    {
        if (!File.Exists(_pairedPath))
        {
            return new List<PairedDeviceRecord>();
        }

        try
        {
            var json = File.ReadAllText(_pairedPath);
            return JsonSerializer.Deserialize<List<PairedDeviceRecord>>(json) ?? new List<PairedDeviceRecord>();
        }
        catch
        {
            return new List<PairedDeviceRecord>();
        }
    }

    private void SavePairedListInternal(List<PairedDeviceRecord> list)
    {
        var json = JsonSerializer.Serialize(list, new JsonSerializerOptions { WriteIndented = true });
        File.WriteAllText(_pairedPath, json);
    }

    private static string GeneratePin() => RandomNumberGenerator.GetInt32(0, 1_000_000).ToString("D6");

    private static string HashToken(string token)
    {
        var bytes = SHA256.HashData(Encoding.UTF8.GetBytes(token));
        return Convert.ToHexString(bytes);
    }
}
