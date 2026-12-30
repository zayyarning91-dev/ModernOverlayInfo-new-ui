# Prompt for Google AI code review

Review this Android project (ModernOverlayInfo New UI, package com.modern.overlayinfo.newui, a separate new app beside the original ModernOverlayInfo) as a senior Android engineer. Read the actual code, not just the README.

Check specifically:
1. Bugs, crashes, race conditions, memory leaks, ANR risks
2. Background CPU/battery waste — especially work done for disabled sections/labels (must be zero work when off), timers, polling, network fetches
3. Overlay window handling: flashing, moving neighbours, redundant redraws/layout updates
4. Root/Shizuku shell usage: safety, injection risk, blocking calls, error handling
5. Data honesty: any place a value could be faked, estimated, stale, or substituted (battery-side vs charger-side, live vs max/contract)
6. Code quality: dead code, duplication, overly large classes, poor structure
7. Security/privacy: API keys, exported components, log redaction, permissions
8. Performance: allocations in hot paths, string building, view rebuilds

For each finding: file + line, severity (critical/high/medium/low), why it matters, and a concrete fix recommendation. Separate verified findings from speculation. End with a prioritized top-10 fix list and what you would improve first.
