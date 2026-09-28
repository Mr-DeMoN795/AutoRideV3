# REQUIREMENTS — current rebuild contract

## Functional
- Support selected Jeeny, Petra Ride, and ALL_SUPPORTED modes with strict package routing. Debug simulators are separately gated by `TaxiAppPolicy`.
- Construct a provider-scoped order snapshot from visible accessibility nodes; require correlated accept/fare/ETA evidence and a safe action target.
- Apply configured price threshold and maximum ETA. Missing required facts wait for more evidence. A blocked location is manual; an unknown location waits through its grace period. A complete nonmatch is a REJECT decision, with actual reject execution subject to the user's opt-in and provider support.
- Preserve explicit stop, account/device/subscription eligibility, kill switch, blocked-location warning, optional sound/navigation, and overlay behavior.
- Record bounded session summaries in `diagnosticSessions` through a single Firestore writer. Never store raw rider identity or address in traces.

## Engineering
- Keep provider logic separate and scanner code free of Firebase imports. Event/source-first acquisition, bounded retries, package safety, and post-click confirmation remain mandatory.
- Validate unit tests, Kotlin compilation, lint, debug assembly, release/R8, and controlled device behavior before a release claim. CI compilation with placeholder Firebase config is not equivalent to an installed build with the user's Firebase project.
- The source does not provide a measured end-to-end accept time. Do not interpret trace `deltaMs: 0` as zero-millisecond latency.

## Open verification
- The tracked Firestore rules must be synchronized with the deployed close-transition rule; the reporter's asynchronous failed-close persistence/retry needs review.
- Simulator decisions cannot be explained per offer from current token-only traces; the Jeeny tester's 10-second timeout increments Declined, and the Petra tester uses 45 seconds and fixed/custom examples.
- Real-device confirmation and restart/process-death checks remain external to source and CI.
