# Povitr Pustok <version>

<One-line summary of the release.>

## Highlights

- <User-visible change.>

## Fixes

- <Bug fix and the user impact.>

## Data and corpus

- <Corpus version, schema changes, migrations, or "No corpus or database-schema changes.">

## Upgrade

- <What happens when installing over the previous release; note preserved bookmarks/reading state.>
- Requires Android 11 (API 30) or newer.
- If this release adds user-data features (notes, highlights, tags), carry the export-first
  wording: remind readers that downgrading the app erases saved data and to export first.

## Verification

- APK SHA-256: `<value>`
- AAB SHA-256: `<value>`
- Signer certificate SHA-256:
  `AD:D0:11:B3:87:7E:31:63:BE:D1:4E:0A:A8:A4:FB:AD:B6:F8:3E:A1:23:5B:38:42:AC:ED:C7:99:35:26:A2:61`
- Signed with APK Signature Scheme v3.
- JVM tests: `<count> / 0 failed / <skips> expected skips`.
- Instrumented tests: `<count> / 0 failed / <skips> expected skips`; lint 0.

## Licence and corpus

The application code is licensed under **Apache-2.0**. The Konkani Bible text, its source XML,
and the derived SQLite databases are © **Archdiocese of Goa and Daman**, used with the rights
holder's permission, and are **not** covered by Apache-2.0. A built APK containing the corpus is
distributed under that permission. The app is independent and is not produced by the Archdiocese.

## Install

- **Obtainium:** add `https://github.com/AlexJoaquimPereira/PovitrPustok` and refresh. The
  repository is public, so no token is required; if it is made private again, configure a GitHub
  token with read access.
- **Manual:** download the APK and verify it against `SHA256SUMS`.
