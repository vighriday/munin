# Security policy

Munin holds a person's viewing history, so a security problem in it is a privacy problem. Thank you for reporting one.

## Reporting a vulnerability

Please report it privately through [GitHub's private vulnerability reporting](https://github.com/vighriday/munin/security/advisories/new). Don't open a public issue for it.

Include what you found, the steps to reproduce it, the version or commit, and what an attacker could do with it. You'll get an acknowledgement within three days and a plan within ten.

## What counts

These are in scope:

- Anything that sends a memory, a search, a question, an image or other user data off the device in a way [docs/PRIVACY.md](docs/PRIVACY.md) says it shouldn't, including a way around the privacy router or the AI ledger.
- Capture reading a screen it should refuse: chats, comments, stories, feeds, text fields, or any app other than Instagram and YouTube.
- Any way for the accessibility service to act in another app.
- Weaknesses in the encrypted vault, its key handling, the app lock or the backup format.
- The web app or the Chrome extension leaking stored memories, or loading code from outside the build.

Out of scope: problems that need a rooted or already compromised device, social engineering, and denial of service against the free Firebase tier.

## Supported versions

Only the latest commit on `main` and the latest release are supported.
