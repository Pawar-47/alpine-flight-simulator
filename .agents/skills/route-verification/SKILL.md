---
name: route-verification
description: Android route testing and debugging
---
Run the gates in AGENTS.md. On failure capture the first exception, device API, renderer and control sequence. Compare the same sequence in FlightTest and RouteTest to separate physics from GL or input faults. Retest both impacts after fixes.
