# PC Connect — Windows Host

A standalone WPF dashboard scaffold for a Windows 10/11 host app. It targets **.NET 8 (`net8.0-windows`)** and is intentionally local-only and inactive: this project is a UI and service-boundary foundation, not a remote desktop implementation.

## Current status

- Host status is explicitly **Offline**. `InactiveHostRuntimeService` reports local status only and opens no listener or socket.
- Connected devices and paired devices are zero. There is no pairing store or pairing protocol.
- Pending access requests are empty. Accept and reject controls are visibly disabled; there is no request queue or automatic acceptance.
- Screen capture, input control, secure transport, and request decision interfaces are contracts only. No implementations are provided or registered.
- The dashboard has no dummy stream, no screen capture, no remote input, no network activity, and no Windows firewall or security-setting changes.

## Requirements

- Windows 10 or Windows 11, with a supported .NET 8 SDK (recommended) or .NET 8 Desktop Runtime for running a framework-dependent build.
- Visual Studio 2022 with the **.NET desktop development** workload is optional; the .NET CLI is sufficient.

## Build and run (PowerShell)

From this directory:

```powershell
dotnet --info
dotnet restore .\PcConnect.WindowsHost.csproj
dotnet build .\PcConnect.WindowsHost.csproj --configuration Debug
dotnet run --project .\PcConnect.WindowsHost.csproj
```

For a Release build:

```powershell
dotnet build .\PcConnect.WindowsHost.csproj --configuration Release
```

Optional framework-dependent Windows x64 publish:

```powershell
dotnet publish .\PcConnect.WindowsHost.csproj --configuration Release --runtime win-x64 --self-contained false
```

To build on a non-Windows machine with the .NET SDK, the project enables Windows targeting. WPF apps can only be launched and meaningfully UI-tested on Windows.

## Windows setup and manual test checklist

1. Install the .NET 8 SDK or open the project in Visual Studio 2022 with the .NET desktop workload.
2. Build and run using the commands above. This scaffold does not need administrator rights.
3. Confirm the header and local status both say **Offline**, the detail says no host runtime/listener is running, and device counts are zero.
4. Click **Refresh status**. The displayed timestamp should update; the status remains Offline and the message confirms that no network activity occurred.
5. Confirm the paired-device panel says no devices are paired and the access-request panel says no pending requests.
6. Confirm Accept and Reject are disabled. There should be no stream, capture activity, remote cursor, input injection, listener, or Windows firewall prompt.
7. Resize the window and check that the page scrolls vertically without hiding the capability and safety notes.

There are no automated tests in this scaffold yet. In the provided Linux sandbox, a temporary .NET SDK 8.0.428 was used to cross-build the Release configuration successfully (0 warnings, 0 errors). WPF cannot be launched or UI-tested here; perform the manual UI checks above on Windows before treating the host UI as validated.

## Project layout

```text
windows/
├── PcConnect.WindowsHost.csproj
├── README.md
├── SECURITY.md
├── App.xaml                     # WPF application resources and startup
├── App.xaml.cs
└── src/
    ├── MainWindow.xaml          # Host dashboard
    ├── MainWindow.xaml.cs       # Wires the safe inactive service
    ├── Services/
    │   ├── IHostRuntimeService.cs
    │   └── HostCapabilityContracts.cs
    └── ViewModels/
        ├── DashboardViewModel.cs
        └── RelayCommand.cs
```

## Architecture and extension boundary

`IHostRuntimeService` is read-only status used by the dashboard. `InactiveHostRuntimeService` is the only runtime implementation. `HostCapabilityContracts.cs` contains future-facing interfaces for screen capture, input, transport, and per-request user decisions; those interfaces are intentionally not wired to a concrete service.

Future work should preserve that split and add a capability only when its threat model, consent flow, authentication, transport protection, and tests are ready. In particular, request acceptance must remain an explicit action for a specific, validated request; do not add unattended access or auto-accept behavior as a shortcut.

## Phased roadmap

1. **Foundation and UX:** add Windows CI/build validation, UI automation coverage, structured local diagnostics, and keyboard/accessibility review while the host remains inactive.
2. **Identity and pairing design:** define device identity, explicit user-initiated pairing, key lifecycle/revocation, replay protection, and a documented threat model before opening any transport.
3. **Secure, opt-in transport:** implement authenticated encrypted sessions, least-privilege firewall behavior, clear consent/expiry, audit events, and failure-closed behavior; test abuse and network boundaries.
4. **Permission-gated capabilities:** add isolated capture and input adapters only after consent, secure transport, session indicators, revocation, and independent security review are verified. Keep every session user-visible and manually authorized.
