# Snap Copy for Android

Run the applicable checks below before handing back changes. Work from the repository root. Limit formatting to files you edited and preserve unrelated changes.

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

## Commit Messages

- Never create or amend a Git commit.
- Leave all changes uncommitted for manual review.
- Always provide a suggested commit message after completing changes.
- Start with a concise, descriptive title summarizing the overall changes.
- Separate the title from the bullet points with a blank line.
- Format supporting details as bullet points using `-`.
- Use concise, imperative language (Add, Fix, Update, Remove, Refactor).
- Use one bullet point per logical change.
- Group related changes together.
- Avoid unnecessary implementation details.
- Include only changes made during the current task.
- Do not include conventional commit prefixes, emojis, trailing periods, or AI attribution.
- Provide the entire commit message in a single code block for easy copying.

### Example

```text
Improve application functionality and simplify the build process

- Add automated build and validation steps
- Update configuration for development and production environments
- Simplify existing functionality and remove duplicate logic
- Update documentation and related instructions
```
