# Agent instructions for Snap Copy Android

## Start here

[README](README.md) · [Privacy policy](PRIVACY.md) · [License](LICENSE) · [Handoffs](handoffs/README.md) · [Changelog](CHANGES.md)

Run `git status --short` and review the relevant diff before editing. Preserve unrelated changes.

| Task         | Where to start                                                                                                                                                                                                                                                        |
| ------------ | --------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------- |
| Entry points | Start with [MainActivity](app/src/main/java/cc/snapcopy/app/MainActivity.kt) for links and lifecycle, [QrCameraActivity](app/src/main/java/cc/snapcopy/app/QrCameraActivity.kt) for scans and [Sender](app/src/main/java/cc/snapcopy/app/Sender.kt) for Reverse Copy. |
| Downloads    | Trace [GalleryViewModel](app/src/main/java/cc/snapcopy/app/GalleryViewModel.kt) and [GalleryState](app/src/main/java/cc/snapcopy/app/GalleryState.kt). Exercise retry, duplicate cleanup and backgrounding with a locked gallery.                                     |
| Verification | Use [build and test](README.md#build-and-test). Start with `./gradlew :app:testDebugUnitTest` on Unix or the Windows wrapper below. Report which checks used a device.                                                                                                |

Run the applicable checks below before handing back changes. Work from the repository root. Limit formatting to files you edited.

## Current contract and clean deployments

- No backward compatibility and no migrations. Keep one current API, event protocol, client
  format and complete database schema. Remove superseded code, adapters and examples.
  Update tests and affected documentation in the same change. Never negotiate a legacy format.
- Coordinate breaking changes across the suite. Every API deployment or rollback starts
  with empty transfer storage and the target schema. Follow the
  [Ops reset procedure](https://github.com/ricardosaracino/snap-copy-ops/blob/main/handoffs/sqlite-wal.md).
  Ordinary restarts reuse the current store. Never reset on startup or erase users’ saved copies.
- In Snap Copy Web, use Angular `@defer` only for the header's popup menus. Keep the
  triggers available immediately and open the requested menu on the first click or keypress.
  Render dialogs, key prompts and transfer views directly. Never use RxJS `defer()`.
  Cover cancellation, cleanup and retries in tests.

## Git permissions

- Leave edits unstaged for review by default. A request to commit authorizes staging and committing the requested work. A request to push also authorizes the necessary commit and a normal push to the requested branch, including `main` when specified.
- Apply permission only to the repositories and changes in the current request. For a multi-project request, check each repository separately. Preserve unrelated staged, unstaged and untracked work.
- Review the diff, run applicable checks and verify the destination before pushing. If the remote advances, inspect the new commits and revalidate the combined result. Verify the remote commit and report any failed or skipped checks.
- Get separate explicit authorization for history rewrites, force pushes, tags, releases, signing, store submissions and deployments. A Git push alone grants none of these permissions.

## Handoff lifecycle

Use the [handoff index](handoffs/README.md) as the source of status. Read the relevant brief and check the current branch before resuming work. Keep one row per brief and update it in the same change as the work.

- **Planned** records a proposal. **In progress** means work has started. **Blocked** names the dependency and what would unblock it.
- **Partial** separates working behaviour from outstanding scope. **Implemented** requires a link to the implementation or delivered document and verification evidence. Record release status separately.
- **Archived** retains the history of a retired or superseded item. Link its replacement or explain why it ended. Reopen the existing item if work resumes.

For a new brief, use `handoffs/<topic>.md`. Record the goal, owning component, current behaviour, remaining work, relevant files, checks and results, and the next concrete action. Keep secrets and personal data out of examples. Use the existing guide directly when it already covers the topic.

## Project scope

- Work in `snap-copy-android` only by default. Change another repository or run its tools only
  when the user explicitly includes that repository in the current task. This applies to
  the API, Web, Ops and every other project, including their documentation.
- Permission covers only the requested work and ends with that task. Never carry it forward
  to a later request. “Continue” keeps the current scope. “All instances” means all instances
  within the authorized repositories. A shared API contract does not expand that scope.
- When another project needs a matching change outside the current scope, finish the Android work
  and report the dependency. Leave that project for its own maintainer.
- When a change affects the architecture shown in the [project README](README.md#architecture),
  update the Mermaid diagram and accompanying text in the same task. Check node names, connections
  and API paths against the implementation and verify that the updated diagram renders.
- When the user explicitly includes Ops in the current task, follow `../snap-copy-ops/AGENTS.md`.
  Update the relevant sections of `../snap-copy-ops/README.md` for changes to production settings,
  deployment, verification or rollback. Preserve existing edits and use placeholders for secrets.
- Apply the same Git permissions to Ops when the request includes it. Report any remaining cross-project work.

## UI consistency

- Follow the existing design system and visual conventions.
- Reference similar screens and components before implementing changes.
- Reuse existing components, styles, utilities, and design tokens.
- Maintain consistent colors, typography, spacing, sizing, alignment, borders, corner radii, shadows, and icons.
- Follow established layout, formatting, and interaction patterns.
- Preserve responsive behaviour, accessibility, and interactive states.
- Avoid hardcoded values, arbitrary styling, and unnecessary overrides.
- Do not introduce new visual conventions or redesign unrelated elements unless explicitly requested.
- Verify visual consistency and check for regressions before completing changes.

### Android-specific guidelines

- Reuse `SnapCopyTheme`, `MaterialTheme` color roles and existing typography styles. Do not invent
  font sizes or copy colors from mockups. Check the default palette and system light and dark modes.
- Use `SnapCopyDialog` for dialogs, `DialogOption` for choices and `ProgressDialog` for ongoing work.
  Keep titles, body text, spacing, actions and input behavior consistent across screens.
- Before adding or changing a control, find the existing implementation and its other callers.
  Share the component, including its interaction, enabled states and accessibility behavior.
  If matching controls need a change, update their shared implementation and check every caller.
- Use `HeaderBackButton` for the gallery and scanner. Back and Options share `HeaderIconButton`
  for their shape, size, insets and theme colors. Keep both gallery controls aligned and enable
  or disable them together, including while the scanner opens.
- Keep Theme, Save location and Privacy in the top-right `GalleryOptions` menu. Use the same
  menu labels as the dialog titles.
- Use `FloatingControlSurface` for the header buttons and centered bottom bar. Show Lock beside
  Options only for unlocked secure transfers. Give the bottom actions equal widths. Use Dedup,
  Scan and Download for receiving, and Choose files, Scan, Burn and Upload for sending. Show Burn
  only when at least one upload can be edited. Keep Retry failed in the transfer action’s position.
  Use the theme’s primary color for the gallery scrollbar.
- Use the shared `ChoiceDialog` for Save location, Theme, Privacy and similar choices.
  Follow Save location’s layout with stacked, full-width `DialogOption` rows, a leading icon,
  a left-aligned label and supporting text. Keep the shared spacing, selection tint, outline
  and accessibility semantics.
- For multi-step flows such as Deduplicate, keep one `SnapCopyDialog` open. Use `DialogPage`,
  `choicePage` and `progressPage` to change the contents and actions in place.
- In these dialogs, tapping a row only changes the pending selection. Keep Cancel and Continue
  together. Continue applies the choice, Cancel discards it and Delete requires separate confirmation.
- Use `rememberToast()` for brief messages across screens. It passes the theme’s primary text
  color to Android’s native toast. Android controls the final appearance. Keep actions such as
  Retry in the screen itself. Avoid parallel snackbars and custom toast overlays.
- Use `MaterialTheme.colorScheme.primary` for scanner instructions and feedback. Pair it with
  a themed surface so text stays legible in light and dark modes.
- Compare matching controls on screen and test their layout and interaction before handing back UI
  changes.

## Format changed files

Read the applicable `.editorconfig` and `.gitattributes` rules first. Exclude generated files, build output, and signed downloads under `releases/latest/download/`.

- **Kotlin, Compose, Gradle Kotlin DSL, and XML** — Use Android Studio's **Reformat Code** on the edited ranges with EditorConfig enabled. If the IDE is unavailable, apply the rules below directly and run the file checks. The current build defines no ktlint or Spotless tasks.
- **JSON and Markdown** — If Prettier is installed, run `prettier --write` followed by `prettier --check` with the quoted paths you changed. Preserve intentional Markdown line breaks.
- **Resources and metadata** — Parse changed XML and JSON files. Keep Android resource placeholders and significant whitespace intact.

## Verify EditorConfig

Run `editorconfig-checker` on the changed paths when available. Otherwise run a local script that checks those files against the effective settings below. Review Android Studio's Kotlin-specific rules separately.

- Use UTF-8 without a BOM, two-space indentation, LF endings, a final newline, and no trailing whitespace unless overridden.
- For `.kts`, XML, and Kotlin under `app/src/main/` and `app/src/debug/`, use a 100-character line limit and two-space continuation indents.
- Keep Kotlin opening braces on the same line. Allow trailing commas in declarations and calls. Keep one blank line after class headers in main and debug Kotlin files.
- For Kotlin under `app/src/test/` and `app/src/androidTest/`, preserve the existing indentation width and line endings. Both settings are unset. The main source line limit does not apply.
- Preserve CRLF in `gradlew.bat`. Markdown allows trailing spaces and has no line limit.

## Build, lint, and test

For code, resource, manifest, dependency, or build changes, use the checked-in Gradle wrapper with JDK 21, Android SDK Platform 37.1, and Build Tools 36.0.0. On macOS or Linux, use `./gradlew` in place of `.\gradlew.bat`.

```powershell
.\gradlew.bat :app:assembleDebug
.\gradlew.bat :app:testDebugUnitTest :app:lintDebug :app:lintRelease
```

Review both lint reports in `app/build/reports/`. Add or update regression tests for changed behaviour. Use MockWebServer for transfer tests and Robolectric for local Android behaviour.

For changes to Compose UI, QR scanning, app links, lifecycle, or storage, also run the device suite on an available test emulator or dedicated test device.

```powershell
.\gradlew.bat :app:connectedDebugAndroidTest
```

Use a separate emulator if the signed release is installed. Leave the user's installed app and data intact.

## Before finishing

Fix new issues, rerun affected checks, and review the diff. Keep lint rules and baselines intact. Report which checks passed, failed, or were skipped and why. If the SDK or a device is unavailable, complete the independent checks and identify what remains unverified.

## Documentation and handoff

- Keep the README introduction and navigation above the detailed sections. Preserve section anchors, examples and third-party notices. Keep the case-sensitive `PRIVACY.md` link intact.
- Check relative links, heading targets and the final diff. Keep policy wording and licensing terms intact during layout changes.
- Summarize the change, checks run, remaining risks and next step if work is unfinished. Include the Android version and device or emulator used for UI checks.

## Commit messages

- For uncommitted work, suggest one commit message.
- For similar changes across Snap Copy projects, follow the user's example or a recent matching
  commit in a related repository within the current scope. Reuse the title, bullet wording,
  and order for shared changes.
- Adapt only the version and project-specific details. Include only changes made during this task.
- Start with a concise, descriptive title summarizing the overall changes.
- Separate the title from the bullet points with a blank line.
- Format supporting details as bullet points using `-`.
- Use concise, imperative language (Add, Fix, Update, Remove, Refactor).
- Use one bullet point per logical change.
- Group related changes together.
- Avoid unnecessary implementation details.
- Do not include conventional commit prefixes, emojis, trailing periods, or AI attribution.
- Provide the entire commit message in a single code block for easy copying.

### Version bump example

```text
Bump application version to 1.2.0

- Update package version and synchronize the lockfile
- Record the version change in the changelog
```

## Changelog and release notes

Maintain two changelog files in the project root.

- `CHANGES.md` — Complete GitHub release history without store restrictions.
- `CHANGES_STORE.md` — Concise, user-facing release history formatted for the applicable store.

### During development

- Automatically update both files whenever relevant changes are made.
- Create missing files with `# Changelog` and `## Unreleased`.
- Record pending changes under `## Unreleased`.
- Consolidate related changes and avoid duplicate entries.
- Update existing entries when refining the same feature.
- Remove pending entries for reverted changes.
- Preserve unrelated entries and previously published release history.
- Keep version numbers consistent across both files.
- Never require a separate request to update either changelog.

### GitHub release notes (CHANGES.md)

- Maintain a comprehensive history without character limits.
- Include features, improvements, bug fixes, performance optimizations, security updates, breaking changes, dependency updates, and technical improvements.
- Include relevant architectural, infrastructure, and build changes.
- Document clean deployment and coordinated release steps.
- Use descriptive Markdown bullet points.
- Group changes under the following headings, omitting empty sections.
  - `### Added`
  - `### Improved`
  - `### Fixed`
  - `### Removed`
  - `### Security`
  - `### Breaking Changes`
  - `### Technical Changes`
- Format entries for direct use in GitHub Releases.

### Store release notes (CHANGES_STORE.md)

- Maintain a concise summary of user-facing changes.
- Use short, plain-language bullet points.
- Describe changes from the user's perspective.
- Prioritize significant features, improvements, and bug fixes.
- Exclude internal implementation details, refactoring, tests, formatting, and maintenance unless they directly affect users.
- Avoid technical jargon, promotional language, and unnecessary detail.
- Apply the applicable store's character limits to each version independently.
- Consolidate or shorten entries as necessary without removing details from `CHANGES.md`.
- Keep release notes ready to copy and paste into the applicable store.

### Store-specific requirements

- **Google Play**
  - Maximum 500 Unicode characters per language.
  - Include the appropriate Play Console locale tags on separate lines.
  - Avoid promotional language.

- **Chrome Web Store**
  - Provide a short version heading and concise bullet points.
  - Preserve the existing store listing description.

- **Microsoft Store**
  - Maximum 1,500 characters for the What's New section.
  - Leave the section blank for the first submission.

### When preparing a release

1. Verify the target version against the project's release configuration.
2. If the version is unclear, leave entries under `Unreleased` and report the discrepancy.
3. Compare changes against the last published version when available.
4. Move applicable entries in both files under `## [VERSION] - Draft`.
5. Reuse existing drafts and prevent duplicate version headings.
6. Leave future changes under `## Unreleased`.
7. Verify that both files accurately represent the same release.
8. Validate store character limits, including spaces and line breaks.
9. When publication is confirmed, replace `Draft` with the actual release date in `YYYY-MM-DD` format.
10. Keep releases in reverse chronological order.

### Release restrictions

- Never invent changes, version numbers, or release dates.
- Never automatically increment version numbers.
- Never apply store restrictions to `CHANGES.md`.
- Never modify previously published release history unless explicitly requested.
- Follow [Git permissions](#git-permissions) for commits, pushes and releases.
