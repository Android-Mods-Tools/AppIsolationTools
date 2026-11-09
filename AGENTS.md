# App Isolation Tools

- Keep this app and its engine changes local only. No GitHub publication or release upload until the user explicitly authorizes publication again.

- Kotlin, SDK 37, Android 16/17. Target APKs are never modified or instrumented.
- No target Java/JNI/native hooks, verdict replacement, maps filtering or syscall spoofing.
- The manager has no service, periodic worker, boot job or resident daemon.
- Root actions use fixed commands, bounded I/O, atomic policy writes and reversible backups.
- Backend integration changes require exact scope tests including isolated processes and Android users. Keep nonselected app behavior unchanged.
- Never restart Android, zygote, SystemUI or Home automatically. Engine staging is distinct from activation and verification.
- Release APKs only. Keep keys/passwords private and back up per app. All release binaries must have matching public source and build instructions.
- Third-party target APKs, decompiled source and personal logs stay in root .workspace.
