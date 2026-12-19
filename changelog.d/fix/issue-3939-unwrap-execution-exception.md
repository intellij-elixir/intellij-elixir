### Bug Fixes

- **Debugger calls now report the underlying `OtpErlangExit` when the debug server process dies during a timed mailbox wait, instead of a raw `ExecutionException`.** Refs #3939.
