# Shriftik MCP Publish

## Overview

Use the production Shriftik MCP at `https://shriftik.ru/mcp` as the default publication path. The endpoint uses HTTP Basic auth from `SHRIFTIK_MCP_USERNAME` and `SHRIFTIK_MCP_PASSWORD`; never hardcode or print those values.

For direct legacy PHP/MySQL work, preview repair, bulk legacy imports, deletion, or recovery when MCP cannot perform the requested operation, read [references/legacy-php-mysql-workflow.md](../references/legacy-php-mysql-workflow.md). Do not load that reference for ordinary MCP publication.

## Codex MCP Config

Native Codex streamable HTTP MCP config needs a full `Authorization` header value from an environment variable. Keep `SHRIFTIK_MCP_USERNAME` and `SHRIFTIK_MCP_PASSWORD` as the source values, then derive `SHRIFTIK_MCP_AUTH` as `Basic <base64(username:password)>`.

Add this to `C:\Users\KRT\.codex\config.toml`:

```toml
[mcp_servers.shriftik_mcp]
enabled = true
url = "https://shriftik.ru/mcp"
tool_timeout_sec = 120
default_tools_approval_mode = "prompt"

[mcp_servers.shriftik_mcp.env_http_headers]
Authorization = "SHRIFTIK_MCP_AUTH"
```

The bundled helper script can use only `SHRIFTIK_MCP_USERNAME` and `SHRIFTIK_MCP_PASSWORD`; it constructs the Basic header at runtime.

After changing User env or `config.toml`, restart Codex so the native MCP connection can inherit the values. In a running thread, use `tool_search` for `shriftik mcp` if the native tools are not visible yet.

## Tools

Expected MCP tools:

- `font_search`: duplicate checks and catalog search. Language filter values are `cyrillic`, `latin`, and `chinese`.
- `font_get`: verify a published slug or UUID.
- `font_validate_candidate`: preflight validation without publishing.
- `font_upload_candidate`: upload a candidate for review.
- `font_publish_submission`: approve and publish an existing submission; requires `confirmPublish=true`.
- `font_upload_and_publish_candidate`: upload and publish in one confirmed call; requires `confirmPublish=true`.

Bundled helper:

- `scripts/call_shriftik_mcp.py`: small JSON-RPC client for remote MCP calls when no native MCP client is configured.
- On Windows, the helper falls back to `HKCU\Environment` if the current process has not inherited newly set User env yet.

## Publication Workflow

1. Pick only public fonts with clear licensing, preferably OFL, and save the license text next to the font file.
2. Check duplicates through MCP with `font_search` for the intended title, slug, family name, and close variants.
3. Validate the font locally before upload: it must be a valid TTF/OTF and include real glyphs for the intended language. For Cyrillic check `А Б В Ж Я а б в ж я Ё ё`; for Latin check `ABCXYZabcxyz`; for Chinese check representative CJK glyphs such as `中文字体汉字`.
4. If the source is a variable font, instantiate a static Regular TTF before upload unless the user explicitly asks for variable publishing.
5. Use metadata with `name`, `slug`, `category`, `licenseCode`, `languages`, `sourceUrl`, optional `designer`, `description`, and `tags`.
6. Prefer native MCP tools when available for search and `font_get`. For upload/publish, use the helper script when the font is non-trivial in size because native tool calls require embedding the whole base64 font payload in the tool arguments.
7. Prefer `font_upload_and_publish_candidate` for one-font confirmed publication. Pass `confirmPublish=true` and keep `allowUpdate=false` for new fonts.
8. Use `allowUpdate=true` only when the user explicitly wants to replace/update an existing published font.
9. After publication, verify with native `font_get`, public API, download URL, and the public page.

## Hard-won Production Rules

These rules are mandatory because the production endpoint is stricter than its
documentation and several failures are easy to misdiagnose:

- The current user limit for an upload is **20,000,000 bytes**. Check the actual
  final TTF/OTF with `stat`/`Get-Item`, never the archive or web page size. Skip
  anything above the limit.
- The only safe publish call shape is the helper's `publish` command. It sends
  `fileName`, `contentBase64`, `metadataJson`, `sourceUrl`, `confirmPublish`,
  `allowUpdate`, plus `licenseFileName` and `licenseContentBase64`. Do not invent
  names such as `fontFileName`, `fontContentBase64`, or `licenseContent` when
  calling the MCP tool directly; those produce schema errors.
- Always call `font_validate_candidate` first and inspect the complete result.
  Publish only when `status=passed`, `licenseStatus=accepted`,
  `duplicateCandidates=[]`, and `glyphCoverage.missingRequiredGlyphs=[]`.
  `font_upload_and_publish_candidate` rejects submissions whose validation did
  not pass, even when the file itself is valid.
- Treat **any** duplicate candidate as a skip, including a warning on `slug`.
  Search at least the exact slug, display name, family without spaces, and the
  likely alternate slug. A search miss does not prove uniqueness: validation's
  SHA-256 duplicate check is authoritative.
- `allowUpdate` must remain `false` for this catalog-filling workflow. Never
  retry a failed publish blindly; search the slug and call `font_get` first in
  case the server committed before returning an error.
- Variable-font conversion must be done before validation. Instantiate at
  `wght=400`, save a static TTF, confirm there is no `fvar` table, and validate
  the saved output (not the source variable file).
- Language enum values are only `latin`, `cyrillic`, and `chinese`. Do not send
  script names such as `hindi`, `arabic`, `japanese`, or `korean`; use `latin`
  when the server cannot represent a script-specific language, while still
  checking the real glyph coverage locally.
- Read `shriftik://taxonomy` (or the live taxonomy endpoint) before choosing a
  category. Never create `sans`, `serif`, `text`, or `ui` categories; use an
  existing category such as `dekorativnye` and put those concepts in tags.
- A 500 from validation/upload is a server-side failure, not permission to
  bypass validation. Record the candidate and exact error, do not resubmit it
  repeatedly in the same batch. Large CJK files are especially prone to this;
  keep them under 20 MB and try at most once more after checking the file and
  metadata.
- For internet downloads use the user's authenticated Chrome through CDP/MCP.
  `raw.githubusercontent.com` may reset the CDP request; the equivalent
  `cdn.jsdelivr.net/gh/google/fonts@main/...` URL has been reliable. Saving a
  response obtained through Chrome to a local file is allowed; direct
  PowerShell/curl downloads are not.
- Publish one family at a time. A batch wrapper may iterate candidates, but it
  must finish search → local checks → validation → publish → live verification
  for one candidate before starting the next.

## Metadata Defaults

Use current taxonomy from `https://shriftik.ru/api/v1/taxonomy`. Supported language values are `cyrillic`, `latin`, and `chinese`. Public categories are legacy-style slugs such as `dekorativnye`, `rukopisnye`, `goticheskie`, `pikselnye`, `graffiti`, and related decorative categories; do not invent `sans` or `serif` slugs.

For a modern readable text/sans font when no better category exists, use `dekorativnye` and tag it with `sans` or `text`. For CJK fonts, set `languages` to include `chinese` and add tags like `chinese`, `cjk`, and `simplified-chinese` when appropriate.

## Helper Examples

List tools:

```powershell
$env:SHRIFTIK_MCP_USERNAME = "<username>"
$env:SHRIFTIK_MCP_PASSWORD = "<password>"
python C:\Users\KRT\.codex\skills\shriftik-mcp-publish\scripts\call_shriftik_mcp.py tools
```

Search:

```powershell
python C:\Users\KRT\.codex\skills\shriftik-mcp-publish\scripts\call_shriftik_mcp.py call font_search '{"query":"Wix Madefor Text","limit":10}'
```

Publish:

```powershell
python C:\Users\KRT\.codex\skills\shriftik-mcp-publish\scripts\call_shriftik_mcp.py publish `
  --font C:\path\font.ttf `
  --license-file C:\path\OFL.txt `
  --metadata-json '{"name":"Font Regular","slug":"font-regular","category":"dekorativnye","licenseCode":"OFL","languages":["cyrillic","latin"],"sourceUrl":"https://example.test/font"}' `
  --confirm
```

## Verification

For slug `<slug>` verify:

- `https://shriftik.ru/api/v1/fonts/<slug>`
- `https://shriftik.ru/api/v1/fonts/<slug>/download`
- `https://shriftik.ru/fonts/<slug>`
- `font_get` through MCP

For every successful slug, use the Chrome CDP request context and record all
three HTTP statuses and the downloaded byte count. Also compare the download
byte count with the `fileSizeBytes` returned by the publish result and compute
SHA-256 when an audit or cumulative-size report is requested. The public v3
routes are the current routes; v1 links in older examples are compatibility
checks only.

If publishing fails with `STORAGE_ERROR` or file write errors, check the production Java container mount for `/srv/shriftik/shared/upl/file`; it must be writable by `site_shriftik`.

If a language value is rejected, check all language sources together: `src/main/openapi/shriftik-api-v2.yaml`, `src/main/openapi/shriftik-public-api.yaml`, `ShriftikV2Service.taxonomy()`, `PublicApiQueryService.LANGUAGES`, MCP parameter descriptions, and the `font_languages_language_check` Flyway migration.

## Operational Notes

- Production env lives on the Moscow server in `/etc/site-secrets/shriftik-java.env`.
- Do not put credentials in this skill, repo files, shell history, or final messages.
- Use server-side env sourcing or local temporary environment variables for calls.
- Do not write directly to Postgres or `/srv/shriftik/shared/upl/file` when the user asked to use MCP.
