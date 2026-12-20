# Security notes

## Shipped behavior in this scaffold

This project is not a remote-access host. Its only concrete service, `InactiveHostRuntimeService`, returns a local offline snapshot. It does not create sockets, register a listener, alter firewall rules, access the display, capture frames, synthesize input, persist device credentials, or accept/reject remote requests. The dashboard is intentionally honest about these unavailable capabilities.

The capability interfaces are architectural seams only. Interface declarations do not provide security controls; a future implementation must not be exposed in the UI or composed into the running app until it has been reviewed and tested.

## Requirements before enabling remote access

Any future transport or control implementation must, at minimum:

- require explicit, revocable, user-visible pairing and consent; do not auto-accept requests or enable unattended access by default;
- authenticate both endpoints and protect traffic with modern, correctly configured encryption; reject untrusted, expired, replayed, or malformed requests;
- bind only where needed, use least privilege, avoid broad firewall changes, and fail closed when configuration or authorization is uncertain;
- separately gate screen capture and input control, show a persistent active-session indicator, and stop promptly on revoke, disconnect, or timeout;
- minimize and protect stored secrets, provide credential rotation/revocation, avoid logging sensitive screen/input content, and document retention;
- validate protocol inputs, rate-limit attempts, audit security-relevant decisions without recording sensitive payloads, and include abuse/security tests;
- obtain an independent threat-model and security review before distribution.

Do not interpret this scaffold, its UI, or its interfaces as a secure or production-ready remote desktop product. No network exposure is enabled by the current code.
