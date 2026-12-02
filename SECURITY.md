# Security Policy

## Reporting a vulnerability

Do not open a public GitHub issue. Email **info@macstab.com** with the subject prefix `[SECURITY]` and include:

- affected version and module (`glassbox-core`, `glassbox-javac`, `glassbox-gradle-plugin`,
  `glassbox-maven-plugin`, an IDE integration)
- build tool, JDK, and IDE with versions if an IDE agent is involved
- reproduction: steps, a minimal project or a failing test
- impact, and the access or trust an attacker needs first

A short report now beats a complete one later; follow-up questions come by email.

## Response

| When | What |
|---|---|
| 72 hours | acknowledgement |
| 7 days | triage: confirmed, needs information, or out of scope |
| during investigation | updates, usually weekly |
| fix ready | release date agreed with the reporter; CVE or GHSA requested where applicable |
| 30 days after the fix release | public advisory |

## Supported versions

Security fixes go to the latest minor and patch of the current major version, and to the previous major version
for 6 months after a new major is released. Older versions get no backports. Releases:
[github.com/macstab/glassbox/releases](https://github.com/macstab/glassbox/releases).

## Scope

The trust boundaries of the build plugins, the policy file and the IDE agents, and what is in and out of scope,
are in the [threat model](docs/release-safety.md#threat-model).

## Credit

Reporters are credited in the advisory and the release notes unless they ask to stay anonymous; say so in the
report, along with the name or alias to use.
