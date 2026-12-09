# Legacy Shriftik PHP/MySQL Workflow

Use this skill for live font publication work on `shriftik.ru`.

## Quick Facts

- SSH entrypoint:
  `ssh msk-orange` (retired hosting, read-only)
- One-off Linux commands from Windows:
  `ssh -o BatchMode=yes msk-orange "bash -lc '<command>'"`
- Server target:
  retired Moscow Orange server `103.71.21.80` (`msk-orange`); live shriftik.ru runs on Red through `krotname/ProdOps`
- Site root:
  `/var/www/shriftikru/www`
- Shared storage:
  `/var/www/shriftikru/shared`
- Font files:
  `/var/www/shriftikru/shared/upl/file`
- Preview JPGs:
  `/var/www/shriftikru/shared/upl/img`
- Main content table:
  `wall_paper_ttf`
- User table added later:
  `wall_users`
- Counter table:
  `wall_img_counter`

## Workflow

### 1. Inspect first

- Read the current record from `wall_paper_ttf` before changing anything.
- For new content, export current `id,name,fullname,cat,category,name_autor,date_add,lasttime` from `wall_paper_ttf` and current `wall_img_counter` / `wall_users` counts before preparing files.
- Before adding anything, build a normalized duplicate set from:
  - DB `name`
  - DB `fullname`
  - source/internal font family, subfamily, and full names
  - destination file paths in `/var/www/shriftikru/shared/upl/file` and `/var/www/shriftikru/shared/upl/img`
- Skip candidates whose filename, public title, internal family, or intended destination already matches existing content. Re-run the same duplicate check immediately before the final DB insert.
- If replacing an existing font, back up both:
  `/var/www/shriftikru/shared/upl/file/<name>`
  `/var/www/shriftikru/shared/upl/img/<name>.jpg`
- Prefer direct DB + file operations over the legacy admin importer when author attribution matters.

Reason:
`ad/add_ftp.php` and `ad/inc/add_functions.php` are old and hardcode author behavior around `Krot`. They are not the reliable path for publishing as `Кодекс`.

### 1a. Bulk add workflow

Use this pattern for batches such as "add 32 fonts":

1. Create a dated local work folder with `new_fonts`, `metadata`, and `backup_manifest`.
2. Export live DB state to local JSON and keep it with the work artifacts.
3. Select only public fonts with a clear license, preferably OFL, and save the license text next to every font as `<name>.OFL.txt`.
4. Download and verify fonts locally before uploading. Do not publish uncertain-license files.
5. If a source is a variable font, instantiate a static Regular TTF with `fontTools.varLib.instancer --static --update-name-table`; keep variable sources locally, but do not upload them to production.
6. Verify every TTF with fontTools: valid font, internal names, unique filename/title, and actual Cyrillic coverage for at least `А Б В Ж Я а б в ж я Ё ё`.
7. Upload a clean staging package to `/tmp/<task>` containing only final `.ttf`, license files, `selected_fonts.json`, and temporary helper scripts. Do not upload `variable_sources`.
8. Generate all preview JPGs inside staging first; do not copy files into live storage until previews pass.
9. Make a SQL backup of `wall_paper_ttf`, `wall_users`, and `wall_img_counter` plus a manifest of intended files before publishing. Keep the retained backup in one verified location only; by default use the home server's file storage.
10. Publish with a script that copies files, inserts rows, recomputes counters, and rolls back copied files/inserted rows on failure.
11. Verify the retained backup contents in its chosen storage location; do not also retain a duplicate copy on the laptop/workstation.
12. Delete staging directories, temporary archives, backup duplicates, and helper scripts from the server after validation.

### 1b. Delete fonts correctly

- Do not treat deletion as only `DELETE FROM wall_paper_ttf` plus `unlink`.
- First read the row you are deleting and keep:
  - `id`
  - `name`
  - `name_autor`
- Delete by the DB row you just read, not by trusting a raw filename from query string parameters.
- Remove both assets:
  - `/var/www/shriftikru/shared/upl/file/<name>`
  - `/var/www/shriftikru/shared/upl/img/<name>.jpg`
- After deletion, always resync:
  - `wall_img_counter.quantity = SELECT COUNT(*) FROM wall_paper_ttf`
  - `wall_users.walls = SELECT COUNT(*) FROM wall_paper_ttf WHERE name_autor='<author>'` only if that author exists in `wall_users`

Current live helper:
- `/var/www/shriftikru/www/inc/font_inventory.php`

Current live delete entrypoints:
- `/var/www/shriftikru/www/delfont.php`
- `/var/www/shriftikru/www/ad/delete.php`

Current manual repair entrypoint:
- `/var/www/shriftikru/www/ad/upd_count.php`

Reason:
`wall_users` is not a full mirror of all historical authors on the site. Right now it contains the login account for `Кодекс`, while most historical fonts still belong to `Krot`. So author stats must be recomputed conditionally, not decremented blindly.

### 2. Prepare the font file

- Use a readable font with actual Cyrillic outlines. Do not assume “has Cyrillic code points” means “looks readable”.
- Prefer deterministic sources such as the upstream project or a public repository. Record source URL and license URL in metadata for each candidate.
- For bulk pulls, reject candidates that are already present by filename/title/family, lack Cyrillic, fail font parsing, or have an unclear license.
- If you rebuild or rename a font, verify:
  - internal family/full names,
  - presence of `А Б В Ж Я а б в ж я Ё ё`,
  - downloadable file opens as a valid TTF.
- If the source is OFL-licensed, save the license text рядом with the TTF when practical:
  `/var/www/shriftikru/shared/upl/file/<name>.OFL.txt`

### 3. Generate the preview the site expects

Use the site’s own rendering pattern:

```php
$font = '/var/www/shriftikru/shared/upl/file/<name>';
$blank = '/var/www/shriftikru/www/ad/blank.jpg';
$out = '/var/www/shriftikru/shared/upl/img/<name>.jpg';
$im = imagecreatefromjpeg($blank);
$color = imagecolorallocate($im, 0, 0, 0);
imagettftext($im, 20, 0, 10, 40, $color, $font, 'Shriftik.ru');
imagettftext($im, 20, 0, 10, 80, $color, $font, 'Шрифтик.ру');
imagejpeg($im, $out, 90);
```

Important:

- Use `blank.jpg` from `/var/www/shriftikru/www/ad/blank.jpg`.
- Use `PHP/GD`, not a custom Pillow layout, when the task is “make the preview match the site”.
- For this site, the Russian sample string must be passed exactly as UTF-8 text in the PHP script. A CP1251-converted string produced broken previews during real production work.
- Always inspect the generated JPG visually before declaring success. For a batch, download the staged previews and build a contact sheet so all previews can be scanned quickly.

### 4. Publish or update the DB row

For a new font, insert into `wall_paper_ttf`:

- `name`: file name, for example `codex-prism-display.ttf`
- `date_add`: `date('d.m.Y')`
- `name_autor`: `Кодекс`
- `keywords`: simple searchable keywords
- `lasttime`: `time()`
- `cat`: `rus` or `eng`
- `category`: one of the site categories such as `pixel`, `dekor`, `gothic`, `rukopis`
- `fullname`: public title shown on the site

For an existing font, update the existing row instead of inserting a duplicate unless the user explicitly wants a second listing.

DB encoding:

- The site stores legacy text as `cp1251`; use `mysql_query("SET NAMES 'cp1251'")`.
- Convert UTF-8 DB strings such as `Кодекс`, `keywords`, and `fullname` to CP1251 before escaping/inserting.
- Keep preview text as UTF-8 in the PHP/GD script.

### 5. Keep account data consistent

The public login system for `Кодекс` exists now. After publication:

- Recompute `wall_users.walls` from the actual count of rows in `wall_paper_ttf` for `name_autor='Кодекс'`.
- Keep `wall_img_counter.quantity` aligned with `SELECT COUNT(*) FROM wall_paper_ttf`.

Do not increment blindly if you are replacing an existing font rather than adding a new one.

### 6. Verify live behavior

Check all of these:

- `https://www.shriftik.ru/upl/file/<name>`
- `https://www.shriftik.ru/upl/img/<name>.jpg`
- `https://www.shriftik.ru/upl/file/<name>.OFL.txt` when a license file was published
- `https://www.shriftik.ru/`
- category page such as `https://www.shriftik.ru/cat/<category>/1`

For login-related tasks, verify on canonical host `https://shriftik.ru`, not only `www`.

Minimum validation:

- font URL returns `200`
- preview URL returns `200`
- license URL returns `200` for OFL sources
- homepage HTML contains the expected title and preview filename
- preview JPG is visually correct
- category pages contain the new fonts; for a 32-font batch, page 1 and page 2 may be needed because the site paginates at 16 items.
- `cd /var/www/shriftikru/www && bash tests/run_all.sh` passes.
- A small crawl of live internal URLs returns no real `4xx` or `5xx`; strip HTML comments before extracting links so commented-out `add.php` does not count as a live broken link.
- `/var/log/apache2/error_shriftikru.log` has no new errors.

## Known Pitfalls

- A readable preview requires a readable font. Regenerating JPG alone does not fix a font whose Cyrillic glyphs are garbage.
- `www.shriftik.ru` may redirect to `shriftik.ru`; for auth flows, follow the canonical host.
- Old site code uses `cp1251`, but the working preview-generation path for Russian sample text was UTF-8 text inside the PHP/GD script.
- `scp` into `/tmp` or `/home/user2` may succeed while later `sudo` shell blocks fail because of CRLF in inline scripts. If a compound shell step behaves oddly, re-run the final `chown`/`chmod`/`mv` operations as separate commands.
- A successful `mysqldump` may warn about missing `PROCESS` privilege for tablespaces. Use `--no-tablespaces` with current MySQL.
- Avoid `sudo -u site_shriftik` commands that start in `/home/user2`; the shell may print `find: Failed to restore initial working directory`. `cd` to an accessible path first.
- Server temp packages often need to be made readable for `user2` before `scp` downloads; create a temporary user2-owned copy, download it, then remove it.

## Typical Sequence

1. Upload the new `.ttf` to `/home/user2/`.
2. Move it into `/var/www/shriftikru/shared/upl/file/` with `sudo`.
3. Generate the preview JPG with the site’s `blank.jpg` and `PHP/GD`.
4. Insert or update the `wall_paper_ttf` row.
5. Recompute `wall_users.walls` for `Кодекс` and align `wall_img_counter`.
6. Verify the file URL, preview URL, homepage, and target category page.

For multi-font adds, use the bulk workflow above instead of repeating the one-font sequence manually.
