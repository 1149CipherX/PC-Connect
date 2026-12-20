namespace PcConnect.WindowsHost.Services;

/// <summary>Read-only, local status presented by the host dashboard.</summary>
public interface IHostRuntimeService
{
    Task<HostRuntimeSnapshot> GetSnapshotAsync(CancellationToken cancellationToken = default);
}

public sealed record HostRuntimeSnapshot(
    bool IsAvailable,
    string Status,
    string Detail,
    DateTimeOffset CheckedAt);

/// <summary>
/// Safe default used by this scaffold. It deliberately starts no listener, makes no network
/// requests, captures no screen, and injects no input.
/// </summary>
public sealed class InactiveHostRuntimeService : IHostRuntimeService
{
    public Task<HostRuntimeSnapshot> GetSnapshotAsync(CancellationToken cancellationToken = default)
    {
        cancellationToken.ThrowIfCancellationRequested();

        return Task.FromResult(new HostRuntimeSnapshot(
            IsAvailable: false,
            Status: "Offline",
            Detail: "The host runtime is not implemented. No listener or remote-control service is running.",
            CheckedAt: DateTimeOffset.Now));
    }
}
