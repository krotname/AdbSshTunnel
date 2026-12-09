# Dumb-LLM Playbook: publish one font safely

This is an intentionally literal runbook. Do not skip steps and do not improvise
field names.

## Inputs

You need: one local `.ttf`/`.otf`, its complete OFL/Apache license text, the
official project URL, and the author's name if known. The final file must be
`<= 20,000,000` bytes.

## Loop

1. Use the user's existing Chrome via CDP/MCP to download the font and license.
   Prefer official GitHub/Google Fonts sources; if GitHub raw resets, use the
   equivalent `cdn.jsdelivr.net/gh/google/fonts@main/...` URL.
2. If the source has `fvar`, create a static Regular at `wght=400` with
   fontTools. Remove/confirm absence of `fvar`. Work only with that output.
3. Check the real output size. If it is over 20,000,000 bytes: write “SKIP:
   oversize” and move to the next candidate.
4. Read `shriftik://taxonomy`. Choose an existing category. For a normal modern
   sans/serif use `dekorativnye`; use tags such as `sans`, `serif`, `text`,
   `display`, or `ui` instead of inventing categories.
5. Make the slug once: lowercase ASCII family plus `-regular`. Search MCP for
   the exact slug, full name, family without spaces, and close slug variants.
   If any result exists, skip. Search is only preliminary; validation is final.
6. Use only these language enum values: `latin`, `cyrillic`, `chinese`. Never
   send `hindi`, `arabic`, `japanese`, or `korean`.
7. Call `font_validate_candidate` with the **actual base64 bytes** and license
   text. Stop unless all four conditions hold:

   - `status` is `passed`;
   - `licenseStatus` is `accepted`;
   - `duplicateCandidates` is exactly empty;
   - `glyphCoverage.missingRequiredGlyphs` is exactly empty.

8. Publish with the bundled helper, not guessed MCP argument names:

   ```powershell
   python C:\Users\KRT\.claude\skills\shriftik-mcp-publish\scripts\call_shriftik_mcp.py publish `
     --font C:\work\family-regular.ttf `
     --license-file C:\work\OFL.txt `
     --metadata-json '{"name":"Family Regular","slug":"family-regular","category":"dekorativnye","licenseCode":"OFL-1.1","languages":["latin"],"sourceUrl":"https://official.example/family","designer":"Author","description":"Короткое описание.","tags":["sans","text"]}' `
     --confirm
   ```

   The helper uses `fileName`, `contentBase64`, `licenseContentBase64`,
   `confirmPublish=true`, and `allowUpdate=false`. Never set `allowUpdate=true`
   in this workflow.

9. If publish returns an error, do not retry immediately. Search the slug and
   call `font_get`; the first request may have committed. A 500 means “record
   and skip”, not “bypass validation”.
10. After `PUBLISHED`, use Chrome CDP to request:

    - `/api/v3/fonts/<slug>`
    - `/api/v3/fonts/<slug>/download`
    - `/fonts/<slug>`

    Require HTTP 200 for all three. Record downloaded byte count and SHA-256.

## Report format

Return one row per candidate:

`name | source | license | bytes | languages | slug | validation | result | live URL`

Also list every skipped candidate with one exact reason: duplicate, unclear
license, oversize, missing glyphs, validation failed, or MCP error. Never claim
an 8-GB or other cumulative total without summing authoritative published
`fileSizeBytes`/download sizes.
