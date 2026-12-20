namespace PcConnect.WindowsHost.Services;

/// <summary>Contract for a future, permission-gated screen capture implementation. No implementation is registered.</summary>
public interface IScreenCaptureService
{
    Task<CapabilityStatus> GetStatusAsync(CancellationToken cancellationToken = default);
}

/// <summary>Contract for a future, permission-gated input-control implementation. No implementation is registered.</summary>
public interface IInputControlService
{
    Task<CapabilityStatus> GetStatusAsync(CancellationToken cancellationToken = default);
}

/// <summary>Contract for a future authenticated and encrypted host transport. No implementation is registered.</summary>
public interface IHostTransportService
{
    Task<CapabilityStatus> GetStatusAsync(CancellationToken cancellationToken = default);
}

/// <summary>Future request handling must always receive an explicit user decision; there is no auto-accept contract.</summary>
public interface IHostRequestService
{
    Task<RequestDecisionResult> DecideAsync(
        string requestId,
        RequestDecision decision,
        CancellationToken cancellationToken = default);
}

public enum RequestDecision
{
    Accept,
    Reject
}

public sealed record CapabilityStatus(bool IsAvailable, string Summary);
public sealed record RequestDecisionResult(bool Succeeded, string Summary);
