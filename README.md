# AI Commit All

[![CI](https://github.com/kamkie/intellij-ai-commit-all-plugin/actions/workflows/ci.yml/badge.svg)](https://github.com/kamkie/intellij-ai-commit-all-plugin/actions/workflows/ci.yml)
[![Plugin Verifier](https://github.com/kamkie/intellij-ai-commit-all-plugin/actions/workflows/plugin-verifier.yml/badge.svg)](https://github.com/kamkie/intellij-ai-commit-all-plugin/actions/workflows/plugin-verifier.yml)
[![CodeQL](https://github.com/kamkie/intellij-ai-commit-all-plugin/actions/workflows/codeql.yml/badge.svg)](https://github.com/kamkie/intellij-ai-commit-all-plugin/actions/workflows/codeql.yml)
[![Security](https://github.com/kamkie/intellij-ai-commit-all-plugin/actions/workflows/security.yml/badge.svg)](https://github.com/kamkie/intellij-ai-commit-all-plugin/actions/workflows/security.yml)
[![Codecov](https://codecov.io/gh/kamkie/intellij-ai-commit-all-plugin/branch/main/graph/badge.svg)](https://codecov.io/gh/kamkie/intellij-ai-commit-all-plugin)
[![License](https://img.shields.io/github/license/kamkie/intellij-ai-commit-all-plugin)](LICENSE)

**AI Commit All** (`pl.devopssolutions.aicommitall`) is an IntelliJ Platform plugin that adds an `AI | Commit | Push` control to the Commit tool window. It generates commit messages with JetBrains Air, JetBrains AI Assistant, or GitHub Copilot and can commit or push all eligible Git changes.

## Status

`v0.1.0`, the first stable release, is available on
[GitHub](https://github.com/kamkie/intellij-ai-commit-all-plugin/releases/tag/v0.1.0).
It passed tagged validation and was submitted to the Marketplace Stable channel
on 2026-10-05 as update `1187809`; JetBrains review is pending.

The earlier `v0.1.0-beta.10` was submitted to the Marketplace beta channel on
2026-10-05 and is under review. No approved public Marketplace release
is available yet: [AI Commit All on Marketplace](https://plugins.jetbrains.com/plugin/34800-ai-commit-all).

Version 0.1.0 requires JetBrains AI Assistant. Air and Copilot support described below is available in builds from this branch.

The release base passed the IntelliJ IDEA, PyCharm, and WebStorm `2026.2`
verifier gates and automated UI matrix. Current release evidence is recorded in
the [v0.1.0 validation report](docs/validation/reports/2026-10-05-v0.1.0.md).

## Requirements

- A JetBrains IDE on IntelliJ Platform build 262 or later with the non-modal Commit tool window.
- Git as the active VCS.
- An available commit-message provider for generation.

Automatic selection prefers bundled Air in IDEA 2026.3, followed by JetBrains AI Assistant and GitHub Copilot. In free IntelliJ IDEA, Copilot can generate messages with both JetBrains providers disabled.

For Air commit messages, the default is GPT-6 Luna at low effort in Codex. If Codex is unavailable, the plugin uses an already configured Air harness, preferring Haiku in Claude or an advertised inexpensive model elsewhere.

## Quick Start

Download `ai-commit-all-0.1.0.zip` from the
[v0.1.0 GitHub release](https://github.com/kamkie/intellij-ai-commit-all-plugin/releases/tag/v0.1.0),
or build the plugin ZIP locally:

```powershell
.\gradlew.bat buildPlugin
```

In the IDE, open `Settings | Plugins`, click the gear icon, choose `Install
Plugin from Disk...`, and select
the downloaded ZIP or `build/distributions/ai-commit-all-<version>.zip`.

Then:

1. Open a Git project in a supported JetBrains IDE.
2. Open the Commit tool window.
3. Use the three-section control:

| Section | Result |
|---------|--------|
| `AI` | Generate a commit message without committing. |
| `Commit` | Generate the message, then commit. |
| `Push` | Commit and push, or push safe outgoing commits when nothing new needs committing. |

When the push state is safe, `Push` pushes silently without the IDE Push Commits dialog, including when the local branch already has unpushed commits from earlier `Commit` runs. Commit-and-push falls back to the dialog only for states such as a missing tracked upstream, an ambiguous push target, unresolved conflicts, an abnormal repository state, or an unsupported push API. The push is always a normal non-force push; a remote that moved ahead surfaces as a standard push failure after the commit.

## Key Settings

Open `Settings | Tools | AI Commit All`.

- Commit-message provider (Automatic, Air, JetBrains AI Assistant, or GitHub Copilot).
- AI generation timeout.
- Completion check interval.
- Clear commit message before AI generation.
- Use AI Commit All for IDE commit and push shortcuts.

## User Limits

- Git is the only supported VCS.
- There is no non-AI fallback message generator.
- Safe push behavior is intentionally conservative.
- Current reviewed screenshots and animation are linked from the user guide; concept graphics are references only.

## Documentation

- [User Guide](docs/user-guide.md)
- [Troubleshooting](docs/troubleshooting.md)
- [Support](docs/SUPPORT.md)
- [Specification](docs/specification.md)
- [Validation](docs/validation/README.md) - maintainer validation map, scenario register, and release checklist.
- [Contributing](CONTRIBUTING.md)
- [Working With AI](docs/WORKING_WITH_AI.md) - guidance for humans preparing AI-assisted repository work requests.
- [Changelog](CHANGELOG.md)
- [Security](SECURITY.md)
