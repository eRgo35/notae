# Web PWA, Phase 3: infrastructure (app host, library key, CORS) — Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.
>
> **Server tasks (1, 2, 4, 5, 7, 9) follow the `c2yz-infra` skill**, not this plan alone: re-read `~/.claude/skills/c2yz-infra/` (SKILL.md, `reference/bastion.md`, `reference/topology.md`, `reference/practices.md`), re-survey live (another session may have changed things), present that task's plan to the maintainer and wait for an explicit "go" before any write, reload, restart or DNS change. Every server change is recorded in the same turn (`changelog.md`, the reference file, `open-items.md`) and the skill directory committed with yadm, as the skill says. Never print the library key or the secret ZIP path segment (write `<secret>`); filter config output by value.

**Goal:** `app.notae.c2yz.com` serves a static site from bastion; files.c2yz.com hands the schola ZIPs only to requests carrying the library key (or, during a transition, the old `Notae/` User-Agent) and answers CORS for the web app; the Android app sends the key; notae.c2yz.com links to the web app.

**Architecture:** One new nginx container on bastion behind the existing host-network Traefik (the c2yz.com pattern: config outside git, deploy script, `nginx -t` in a throwaway container, reload, previous copy kept). The files.c2yz.com nginx gains an `include`d key map (a 600 file only `containers` can read), a key-or-User-Agent map for the transition, and CORS headers driven by `map`s so no `add_header` sits inside an `if`. Shlink needs no change (verified). Android adds one header in the single function every link request goes through.

**Tech Stack:** nginx (docker.io/library/nginx, 1.31.10 live), Traefik v3.7 file provider, rootless podman quadlets (user `containers`, uid 1002 on bastion), BIND on apex, Cloudflare (user's panel), Gatus v5.38.0, Kotlin/Gradle (Android app), GitHub Actions.

**Spec:** `docs/superpowers/specs/2026-12-05-web-pwa-design.md`, section "Hosting and infrastructure" and Phase 3.

## Survey (read-only, 2026-12-05, from forge01 on the VPN)

What was checked live, so the executor knows what is fact and what is assumption. Re-check before acting.

| Fact | Status |
| --- | --- |
| files nginx (`/home/containers/files/nginx/default.conf`, single-file bind mount to `/etc/nginx/conf.d/default.conf`; html dir bind-mounted): `map $http_user_agent $notae` (`~^Notae/[0-9]`), `limit_req_zone $http_x_forwarded_for zone=zip:1m rate=10r/m`, one regex location `^/<secret>/schola(-full)?\.zip$` with `if ($notae = 0) { return 404; }`, `limit_req burst=5 nodelay`, 429, `Cache-Control: no-cache`, `X-Robots-Tag`. Secret segment is 32 chars. | Verified (read via `podman exec files cat`) |
| files.c2yz.com public DNS is **DNS-only (grey)** → 89.168.90.251; VPN (apex BIND) → 10.35.0.5. (`reference/topology.md` says "proxy status not verified": correct it in the first server task's record.) | Verified (dig) |
| files: today `OPTIONS` → 404 (no CORS), browser UA → 404, `Notae/` UA → 200/206, `ETag` + `Last-Modified` + `Accept-Ranges` present. | Verified (curl) |
| **Traefik `compress@file` (default middleware on `websecure`) gzips a full GET of the ZIP** when the client accepts gzip: `Content-Encoding: gzip`, no `Content-Length`. Ranges are not compressed. Browsers always send `Accept-Encoding` and JS cannot override it (Android sends `identity`). | Verified (curl, full GET aborted after headers) |
| **Shlink 5.1.9 already does CORS**: `OPTIONS /nutki` and `/nutki-nightly` with `Origin: https://app.notae.c2yz.com` + `Access-Control-Request-Headers: x-notae-key` → `204`, `access-control-allow-origin: *`, `access-control-allow-headers: x-notae-key` (echoed), `access-control-allow-methods: GET,POST,PUT,PATCH,DELETE`, `max-age: 3600`. `GET` with Origin → `302` with `access-control-allow-origin: *`. Through Cloudflare (czyz.icu has no geo rule). | Verified (curl) |
| After the cross-origin redirect czyz.icu → files.c2yz.com, browsers send **`Origin: null`** to files.c2yz.com (Fetch standard "tainted origin"), so an exact `Access-Control-Allow-Origin: https://app.notae.c2yz.com` fails for short links. | From the Fetch standard, **not tested in a browser**: Task 8 checks it. See decision B. |
| apex BIND answers `app.notae.c2yz.com` **NXDOMAIN, authoritative** → VPN clients cannot reach the app until a BIND record exists. Other bastion sites (c2yz.com, files) are A records → 10.35.0.5 in BIND; VPN clients reach bastion Traefik directly over WireGuard (bastion firewalld allows 443 from 10.35.0.0/24; the sites' routers have no ClientIP rule). BIND has `notae CNAME ergo35.github.io.`; a child name `app.notae` beside a CNAME is legal. | Verified (dig `@10.35.0.1`); zone file **not read** (no sudo on apex) |
| **Cloudflare Universal SSL covers `c2yz.com` and `*.c2yz.com` only**, not `app.notae.c2yz.com` (two levels). A proxied (orange) record would fail TLS at Cloudflare's edge unless Advanced Certificate Manager (paid) is bought. | Cloudflare documentation; **not checked in the panel**. See decision A. |
| bastion nginx image: `mime.types` has `application/wasm wasm;`, **no `webmanifest`** entry; `curl` present (used by the files/nginx healthchecks `CMD-SHELL curl -fsS -o /dev/null http://127.0.0.1/...`). | Verified |
| bastion Traefik `sites.yaml` routers c2yz/ecclesia/matt/matt2/files → `127.0.0.1:<port>`, `certResolver: production` (LE DNS-01 via Cloudflare). Free loopback ports: 41270 (in use: 41234, 41235, 41240, 41250, 41251, 41260, 4190, 8082, 8085, 55501, 55502). | Verified (`podman exec traefik cat`, `ss -ltn`) |
| c2yz.com deploy: `~/work/c2yz.com/nginx/deploy.sh` (stage to `~mike/c2yz-deploy`, one `sudo bash apply.sh`, rsync with `--filter='protect assets/**'`, `nginx -t` in a throwaway `podman run --rm`, `nginx.prev` copy, conf rewritten in place with `cat >` because of single-file bind mounts, `nginx -s reload`). | Verified (read) |
| Quadlet files (`~containers/.config/containers/systemd/{files,nginx}/*.container`), Gatus config, Traefik access log path, BIND zone file. | **Not read**: bastion and apex `sudo -n true` failed; Gatus image has no `cat`. Tasks say what to copy from them. |
| Android: every link request goes through `request()` in `apps/notae-android/app/src/main/kotlin/com/c2yz/notae/platform/LinkLibrary.kt:104` (UA set at :115); callers `downloadLink` (:60) and `checkLinkIncremental` (`ZipPatch.kt:210`, head + range requests at :230, :257); UA value `NotaeViewModel.kt:410` `"Notae/${BuildConfig.VERSION_NAME}"`, passed at :198 and :259. Build-time values today: `buildConfigField("String", "BUILD_IDENTITY", …)` and signing from env vars in `app/build.gradle.kts`; CI secrets in `.github/workflows/release.yml` (preflight list + build step env). `request()` re-sends all headers to every redirect target, other hosts included. | Verified (read) |

## Decisions for the maintainer (answered 2026-12-05)

**Answers:** A1, B1, C1, D1, **E2** (key only to `files.c2yz.com` and `czyz.icu`; the maintainer chose "only my hosts"), F1. Tasks below follow these; where a task describes E1 behaviour, apply the E2 variant (the allow-list rule and its test).

- **A. How `app.notae.c2yz.com` is published in Cloudflare.** A1 (recommended): **DNS-only (grey)** A record → 89.168.90.251; the same country list then applies through bastion's firewalld `geo-allow` ipset (as for photos, drive, git, files; the Cloudflare WAF list is that list plus XK). A2: proxied (orange), which needs Cloudflare Advanced Certificate Manager (paid) for a two-level name. A3: rename the host to one level (e.g. `notae-app.c2yz.com`) and proxy it: changes the approved design.
- **B. `Origin: null` on files.c2yz.com.** B1 (recommended): `Access-Control-Allow-Origin` is echoed for exactly `https://app.notae.c2yz.com` **and** for `null`, so short links (czyz.icu → files) work in browsers; the key stays the gate (requests are uncredentialed and the key is readable in the web app anyway). B2: exact origin only; short links then fail in the web app and users type the files.c2yz.com address (the spec's fallback). Task 8 confirms in a real browser which one is needed.
- **C. Where the app's deploy script and nginx config live.** C1 (recommended): `~/work/c2yz.com/notae-app/` on forge01, beside the c2yz.com deploy, outside the public notae repo (host paths and nginx config stay out of git, as for c2yz.com). C2: `scripts/deploy-web.sh` in the notae repo.
- **D. Stop Traefik gzipping ZIPs.** D1 (recommended): add `excludedContentTypes: [application/zip]` to bastion `compress@file`, so browser downloads keep `Content-Length` (progress) and bastion's 2 ARM cores don't gzip 84–90 MB per download. Affects every bastion router serving `application/zip` (today only files.c2yz.com). D2: leave it; the web app shows indeterminate progress for full downloads.
- **E. Key to every host or only ours.** E1 (recommended, simplest): the apps send `X-Notae-Key` with every link request, to whatever host the typed link and its redirects name (the key is a deterrent readable by anyone with the web app; ADR 0005 keeps addresses out of the app). E2: send it only to `files.c2yz.com` and `czyz.icu`, which builds those names into both apps.
- **F. When the README link goes live.** F1 (recommended): after Phase 2's app is deployed (Task 8). F2: now, pointing at the placeholder.

## Global Constraints

- Header name: **`X-Notae-Key`**. Key: 48 characters `[A-Za-z0-9]` generated in Vaultwarden (entry "Notae library key", added by the maintainer). Never committed, never printed in a session, never in a process argument list on a shared host (pipe it with `curl -H @-`).
- The key is a **deterrent, not access control** (spec): no rotation machinery, no per-client keys.
- CORS allows origin **`https://app.notae.c2yz.com`** exactly (plus `null` if decision B1); `Access-Control-Allow-Headers: X-Notae-Key, Range, If-Range, If-None-Match, If-Modified-Since`; `Access-Control-Expose-Headers: ETag, Last-Modified, Content-Length, Content-Range, Accept-Ranges`; methods `GET, HEAD, OPTIONS`.
- files.c2yz.com keeps the 10 r/min limit (`burst=5 nodelay`, 429); `OPTIONS` must not count against it; a request without the key (and, after the transition, without the old UA) gets the same empty 404 as today.
- Transition: the server accepts the key **or** `^Notae/[0-9]` until the maintainer ends it (Task 9).
- app.notae: HTTPS only (Traefik `websecure`, HSTS from `hsts@file`); `/assets/*` `public, max-age=31536000, immutable`; everything else (`index.html`, `sw.js`, `manifest.webmanifest`, `registerSW.js`, icons) `no-cache`; `.wasm` → `application/wasm`, `.webmanifest` → `application/manifest+json`. No third-party anything.
- Android: keep the User-Agent exactly as is (`Notae/<version>`); no unchecked `unwrap`/`expect`-style shortcuts (`!!`) in production Kotlin; Conventional Commits (`feat(link): …`, `ci(release): …`, `docs: …`); `scripts/check.sh fast` green per task, `full` before merge.
- Server conventions (c2yz-infra): backups `<file>.bak-20261205-<tag>` (use the execution date), hostnames over IPs except firewall/ClientIP, new Traefik files need neighbour SELinux labels (`chcon --reference=sites.yaml`), restart units with `systemctl --user`, never `podman restart`.

## Review Focus

1. **A browser preflight followed by a burst of real requests** (incremental update: head + up to N ranges): preflights must never produce a 429 and must not reduce the GET budget. Test in Task 1 step "preflights don't count".
2. **The short link in a browser** (czyz.icu → files, `Origin: null` after the redirect): if B2 was chosen the web app must show a clear "type the files.c2yz.com address" error, not a generic network failure. Checked in Task 8.
3. **Old Android versions during the transition** (UA only, no key) must keep updating with 200/206/304 exactly as today. Test in Task 1 ("old UA still works") and again in Task 3 with the current Play build.
4. **A wrong or missing key with a browser Origin**: the 404/429 must carry `Access-Control-Allow-Origin` (`always`), so the web app can read the status and say "link refused" rather than "offline". Test in Task 1.
5. **A PWA update while a client still holds the old service worker**: old hashed `/assets/*` must stay served after a deploy (deploy never deletes `assets/`), and `index.html`/`sw.js` must never be cached. Test in Task 5 (two deploys, old asset still 200).

---

### Task 0: Prerequisites the maintainer does

No code. The executor waits until each item is confirmed.

- [x] **Step 1:** Answer decisions A–F above (2026-12-05: A1 B1 C1 D1 E2 F1).
- [ ] **Step 2:** Create the Vaultwarden entry "Notae library key" with a generated 48-character password, letters and digits only.
- [ ] **Step 3:** Add it as a repository Actions secret: `gh secret set NOTAE_LIBRARY_KEY --repo eRgo35/notae` (paste at the prompt).
- [ ] **Step 4:** For local builds, add `notaeLibraryKey=<key>` to `$GRADLE_USER_HOME/gradle.properties` (here `~/.local/share/gradle/`; done 2026-12-05) (outside the repo; `chmod 600`).
- [ ] **Step 5:** Open a sudo window on bastion when Task 1 starts: `! ssh -t mike@bastion.c2yz.com sudo -v`.

### Task 1: files.c2yz.com — key, transition, CORS (bastion, server) — DONE 2026-12-05 (needed `map_hash_bucket_size 128`; see c2yz-infra changelog)

**Files (bastion):**
- Create: `/home/containers/files/nginx/notae-key.conf` (owner containers, mode 600; written by the maintainer, Step 2)
- Modify: `/home/containers/files/nginx/default.conf`
- Modify: `~containers/.config/containers/systemd/files/files.container` (one `Volume=` line)

**Interfaces:**
- Produces: nginx variables `$notae_key` (1 = right key), `$notae_ua` (1 = `^Notae/[0-9]`), `$notae` (1 = allowed), `$cors_origin`; the behaviour Tasks 3 and 8 rely on.

- [ ] **Step 1: Survey and record the "before" codes.** Re-read `default.conf` (redacted: `sed "s#$S#<secret>#g"` with `S` = the html dir name), `files.container` (copy the `Volume=` option style of its existing mounts), `podman inspect files` mounts. From forge01 run the probe script below (save to the session scratchpad, delete at the end); keep the output.

```bash
#!/usr/bin/env bash
# probe-files.sh [key-file-on-bastion]: status lines only; never prints the URL or the key.
set -uo pipefail
U=$(curl -sS -o /dev/null -w '%{redirect_url}' https://czyz.icu/nutki)
code() { curl -sS -o /dev/null -w "%{http_code} acao=%header{access-control-allow-origin} expose=%header{access-control-expose-headers} allowh=%header{access-control-allow-headers}\n" "$@"; }
echo "browser UA, no key:       $(code -H 'Origin: https://app.notae.c2yz.com' "$U")"
echo "old UA, range:            $(code -A 'Notae/0.15.0' -H 'Range: bytes=0-3' "$U")"
echo "preflight right origin:   $(code -X OPTIONS -H 'Origin: https://app.notae.c2yz.com' -H 'Access-Control-Request-Method: GET' -H 'Access-Control-Request-Headers: x-notae-key,range' "$U")"
echo "preflight null origin:    $(code -X OPTIONS -H 'Origin: null' -H 'Access-Control-Request-Method: GET' -H 'Access-Control-Request-Headers: x-notae-key' "$U")"
echo "preflight wrong origin:   $(code -X OPTIONS -H 'Origin: https://evil.example' -H 'Access-Control-Request-Method: GET' -H 'Access-Control-Request-Headers: x-notae-key' "$U")"
echo "wrong key, right origin:  $(printf 'X-Notae-Key: wrong\n' | code -H @- -H 'Origin: https://app.notae.c2yz.com' "$U")"
```

Expected before the change: browser 404 (no acao), old UA 206, all preflights 404, wrong key 404.

- [ ] **Step 2: The maintainer writes the key file** (the session never sees the value):

In their own terminal: `ssh -t mike@bastion.c2yz.com`, then `cd / && sudo -u containers bash`, then:

```bash
read -rs K   # paste the key from Vaultwarden, Enter
umask 077
printf 'map $http_x_notae_key $notae_key { default 0; "%s" 1; }\n' "$K" > /home/containers/files/nginx/notae-key.conf
unset K; exit
```

The executor then checks the shape without the value: `cd / && sudo -u containers sh -c 'stat -c "%U %a" /home/containers/files/nginx/notae-key.conf; grep -cE "^map \\\$http_x_notae_key \\\$notae_key \{ default 0; \"[A-Za-z0-9]{48}\" 1; \}$" /home/containers/files/nginx/notae-key.conf; wc -l < /home/containers/files/nginx/notae-key.conf'` → `containers 600`, `1`, `1` (prints counts only, never the line; anything else: have the maintainer rewrite the file).

- [ ] **Step 3: Back up** `default.conf` → `default.conf.bak-20261205-key` and `files.container` → `/root/files.container.bak-20261205-key` (not in the quadlet dir: a `.bak` there is harmless for hand-written stacks, but keep the dir clean).

- [ ] **Step 4: Write the new `default.conf`** (replace `<secret>` with the real segment by editing the existing location line in place, not by retyping it):

```nginx
# files.c2yz.com: the schola ZIPs (schola.zip, schola-full.zip) only at their secret path, only for Notae:
# the X-Notae-Key header (Android and the web app) or, during the transition, the old Notae/ User-Agent.
# Everything else gets an empty 404. CORS for https://app.notae.c2yz.com (the web app).
include /etc/nginx/notae-key.conf;   # map $http_x_notae_key $notae_key { default 0; "<key>" 1; }  (600, never print)
limit_req_zone $http_x_forwarded_for zone=zip:1m rate=10r/m;
map $http_user_agent $notae_ua {
    default        0;
    "~^Notae/[0-9]" 1;
}
# Transition (2026-12): key or old User-Agent. To end it, see Task 9.
map "$notae_key$notae_ua" $notae {
    "00"    0;
    default 1;
}
map $http_origin $cors_origin {
    default                      "";
    "https://app.notae.c2yz.com" "https://app.notae.c2yz.com";
    "null"                       "null";   # decision B1 only: the Origin browsers send after the czyz.icu redirect
}
# Preflight-only headers: empty (= not sent) for anything but OPTIONS.
map $request_method $cors_methods { default ""; OPTIONS "GET, HEAD, OPTIONS"; }
map $request_method $cors_headers { default ""; OPTIONS "X-Notae-Key, Range, If-Range, If-None-Match, If-Modified-Since"; }
map $request_method $cors_max_age { default ""; OPTIONS "86400"; }
server {
    listen 80 default_server;
    server_tokens off;
    access_log off;
    root /usr/share/nginx/html;
    add_header X-Robots-Tag "noindex, nofollow, noarchive" always;

    location = /robots.txt {
        default_type text/plain;
        return 200 "User-agent: *\nDisallow: /\n";
    }
    location ~ ^/<secret>/schola(-full)?\.zip$ {
        # No add_header inside the ifs below: they inherit these. "always" so 404/429 are readable by the web app.
        add_header Access-Control-Allow-Origin $cors_origin always;
        add_header Access-Control-Expose-Headers "ETag, Last-Modified, Content-Length, Content-Range, Accept-Ranges" always;
        add_header Access-Control-Allow-Methods $cors_methods always;
        add_header Access-Control-Allow-Headers $cors_headers always;
        add_header Access-Control-Max-Age $cors_max_age always;
        add_header Vary Origin always;
        add_header Cache-Control "no-cache" always;
        add_header X-Robots-Tag "noindex, nofollow, noarchive" always;
        # Rewrite-phase returns run before limit_req (preaccess): preflights and refusals never use the rate limit.
        if ($request_method = OPTIONS) { return 204; }
        if ($notae = 0) { return 404; }
        limit_req zone=zip burst=5 nodelay;
        limit_req_status 429;
    }
    location / { return 404; }
}
```

- [ ] **Step 5: Add the key file mount** to `files.container`: `Volume=/home/containers/files/nginx/notae-key.conf:/etc/nginx/notae-key.conf:ro<same label option as the existing default.conf mount>`.

- [ ] **Step 6: `nginx -t` in a throwaway container** with both files mounted, as containers from `/`:

```bash
cd / && sudo -u containers XDG_RUNTIME_DIR=/run/user/1002 podman run --rm \
  -v /home/containers/files/nginx/default.conf:/etc/nginx/conf.d/default.conf:ro,z \
  -v /home/containers/files/nginx/notae-key.conf:/etc/nginx/notae-key.conf:ro,z \
  docker.io/library/nginx:latest nginx -t
```

Expected: `syntax is ok` / `test is successful`. On failure restore the backup and stop.

- [ ] **Step 7: Apply.** `systemctl --user daemon-reload` then `systemctl --user restart files.service` (a new mount needs a restart, not a reload); wait for `podman inspect files --format '{{.State.Health.Status}}'` = `healthy`. Bastion Traefik reaches files on 127.0.0.1:41260, so no Traefik restart.

- [ ] **Step 8: Verify from forge01** with the probe script. Expected:
  - browser UA, no key: `404 acao=https://app.notae.c2yz.com expose=ETag, …` (refusal readable)
  - old UA, range: `206` (transition)
  - preflight right origin: `204 acao=https://app.notae.c2yz.com allowh=X-Notae-Key, Range, If-Range, If-None-Match, If-Modified-Since`
  - preflight null origin: `204 acao=null` with B1, `204 acao=` (empty) with B2
  - preflight wrong origin: `204 acao=` (empty)
  - wrong key: `404 acao=https://app.notae.c2yz.com`

- [ ] **Step 9: Verify with the right key, on bastion**, key read from the file into a pipe, never printed:

```bash
cd / && sudo -u containers sh -c '
K=$(sed -nE "s/.*\"([A-Za-z0-9]{48})\" 1;.*/\1/p" /home/containers/files/nginx/notae-key.conf)
U=$(curl -sS -o /dev/null -w "%{redirect_url}" https://czyz.icu/nutki)
for r in "bytes=0-3" "bytes=-65536"; do
  printf "X-Notae-Key: %s\n" "$K" | curl -sS -o /dev/null -H @- -H "Range: $r" -H "Origin: https://app.notae.c2yz.com" -A "Mozilla/5.0" \
    -w "range $r: %{http_code} acao=%header{access-control-allow-origin} cr=%header{content-range}\n" "$U"
done
E=$(curl -sS -o /dev/null -A Notae/0.15.0 -w "%header{etag}" -I "$U")
printf "X-Notae-Key: %s\n" "$K" | curl -sS -o /dev/null -H @- -H "If-None-Match: $E" -A "Mozilla/5.0" -w "conditional: %{http_code}\n" "$U"
unset K'
```

Expected: both ranges `206` with `acao=https://app.notae.c2yz.com` and a `content-range`; conditional `304`.

- [ ] **Step 10: Preflights don't count.** From forge01: 20 preflights in a row (all `204`), then the "old UA, range" probe → `206`, not `429`. Then 16 old-UA ranges in a row → the 16th or earlier is `429` (limit still works).

- [ ] **Step 11: Other hosts unchanged.** Gatus "files (404 without the secret path)" still success; `https://files.c2yz.com/` → 404; `/robots.txt` → 200.

- [ ] **Step 12: Record.** `changelog.md` (`[bastion] files.c2yz.com: X-Notae-Key (include notae-key.conf, 600) or Notae/ UA during transition; CORS for app.notae; files.service restarted; backups …; verified …`), `reference/bastion.md` (files row: key + transition + CORS + key file path, never the value), `reference/topology.md` (files row "key or UA (transition)"; Cloudflare: files is DNS-only, verified 2026-12-05), `open-items.md` (**[decision]** end of UA transition → Task 9), yadm commit.

**Rollback:** copy `default.conf.bak-20261205-key` back with `cat >` (in place), restore `files.container` from `/root/…`, daemon-reload, restart files.service, rerun Step 8 (expect the "before" output).

### Task 2: Traefik stops gzipping ZIPs (bastion, server; only with decision D1) — DONE 2026-12-05

**Files (bastion):** Modify `~containers/traefik/config/traefik.yaml` (the `http.middlewares.compress` block; the file provider watches this dir, the static part is unchanged so no restart).

- [ ] **Step 1:** Re-read the block; back up `traefik.yaml.bak-20261205-zip` (check its SELinux label matches `sites.yaml` afterwards).
- [ ] **Step 2:** Change `compress: {}` to:

```yaml
    compress:
      compress:
        # ZIPs (files.c2yz.com) gain nothing from gzip, and gzip drops Content-Length (browser progress).
        excludedContentTypes:
          - application/zip
```

- [ ] **Step 3:** Verify: `podman logs --since 2m traefik` shows no config error; from forge01 the full-GET header check (old UA, `Accept-Encoding: gzip, br`, `--max-time 2`, headers to a scratch file) shows `content-length: 84…` and **no** `content-encoding`; `curl -sI -H 'Accept-Encoding: gzip' https://c2yz.com/` still `content-encoding: gzip` (HTML still compressed); HTTP codes of c2yz.com, ecclesia, status-gw, czyz.icu unchanged.
- [ ] **Step 4:** Record (changelog, `reference/bastion.md` Traefik static/middlewares line), yadm commit.

**Rollback:** restore the backup (`cat >` in place), check the label, Traefik reloads by itself.

### Task 3: The Android app sends the key (repo)

**Files:**
- Modify: `apps/notae-android/app/build.gradle.kts` (defaultConfig: `LIBRARY_KEY`)
- Modify: `apps/notae-android/app/src/main/kotlin/com/c2yz/notae/platform/LinkLibrary.kt` (`request`, `downloadLink`)
- Modify: `apps/notae-android/app/src/main/kotlin/com/c2yz/notae/platform/ZipPatch.kt` (`checkLinkIncremental`)
- Modify: `apps/notae-android/app/src/main/kotlin/com/c2yz/notae/core/NotaeViewModel.kt:198,259,410`
- Modify: `.github/workflows/release.yml` (preflight secret list, build step env)
- Modify: `docs/android-release.md` (secrets table), `PRIVACY.md:25` (what a request contains)
- Test: `apps/notae-android/app/src/test/kotlin/com/c2yz/notae/platform/LinkLibraryTest.kt`, `…/ZipPatchCheckTest.kt`

**Interfaces:**
- Produces: `internal const val KEY_HEADER = "X-Notae-Key"` (LinkLibrary.kt); new trailing-default parameter `appKey: String = ""` right after `userAgent` on `downloadLink(...)`, `checkLinkIncremental(...)` and `request(url, headers, userAgent, appKey)`; `BuildConfig.LIBRARY_KEY: String` (empty when the build has no key; then no header is sent).

- [ ] **Step 1: Write the failing tests** in `LinkLibraryTest` (existing `serve`/`send` helpers):
  - `sendsTheLibraryKey`: server records `requestHeaders.getFirst("X-Notae-Key")`; `downloadLink(url, null, null, into, userAgent = "Notae/0.16.0", appKey = "k3y")`; `assertEquals("k3y", key)`; the UA is still `"Notae/0.16.0"`.
  - `sendsNoKeyHeaderWithoutAKey`: same with the default `appKey`; `assertNull(key)` and `assertFalse(it.requestHeaders.containsKey("X-Notae-Key"))`.
  - `keepsTheKeyAcrossARedirect`: first server answers `302` with `Location` = second server; second records the key; `assertEquals("k3y", key)` (decision E1; with E2 this test changes to the allow-list rule).
  - In `ZipPatchCheckTest`: `everyRequestOfAnIncrementalCheckCarriesTheKey`: make `ZipServer` record the key of each request; run a check that patches (an existing patched-path fixture) with `appKey = "k3y"`; assert every recorded key is `"k3y"` and there were ≥ 2 requests (head + range).

- [ ] **Step 2: Run them, expect FAIL** (no `appKey` parameter):
  `cd apps/notae-android && ./gradlew :app:testDebugUnitTest --tests 'com.c2yz.notae.platform.LinkLibraryTest' --tests 'com.c2yz.notae.platform.ZipPatchCheckTest'` → compilation error "No parameter with name 'appKey'".

- [ ] **Step 3: Implement.** In `request`, after the User-Agent line: set `KEY_HEADER` to `appKey` when `appKey.isNotEmpty()` (comment: a deterrent for bots that find the short links, not a secret from users; see the web PWA spec). Thread `appKey` through `downloadLink` → `request`, `checkLinkIncremental` → its two `request` calls and its `full` fallback `downloadLink`. Keep the User-Agent untouched.

- [ ] **Step 4: Build-time value.** In `defaultConfig` of `app/build.gradle.kts`:

```kotlin
// X-Notae-Key for the library link's server (a deterrent against bots, readable in the APK). From the Gradle
// property notaeLibraryKey: ~/.gradle/gradle.properties locally, ORG_GRADLE_PROJECT_notaeLibraryKey in release.yml.
// Empty without it: the app then sends no key.
val libraryKey = providers.gradleProperty("notaeLibraryKey").getOrElse("")
require(libraryKey.matches(Regex("[A-Za-z0-9]*"))) { "notaeLibraryKey may hold only letters and digits" }
buildConfigField("String", "LIBRARY_KEY", "\"$libraryKey\"")
```

  In `NotaeViewModel`: pass `appKey = BuildConfig.LIBRARY_KEY` at :198 and :259 (next to `userAgent = USER_AGENT`).

- [ ] **Step 5: Run the tests, expect PASS**, then `scripts/check.sh fast` → green.

- [ ] **Step 6: Release workflow.** In `release.yml` preflight, add `NOTAE_LIBRARY_KEY: ${{ secrets.NOTAE_LIBRARY_KEY }}` to the env and to the `for name in …` list (the error text already says which secret is missing); in "Build the signed release APK and AAB" add `ORG_GRADLE_PROJECT_notaeLibraryKey: ${{ secrets.NOTAE_LIBRARY_KEY }}`. Update the header comment and `docs/android-release.md` (secrets table row "`NOTAE_LIBRARY_KEY` | The library-link key (`X-Notae-Key`), from Vaultwarden. Not a signing secret, but kept out of git."; the "refuses when a signing secret is missing" sentence → "a release secret").

- [ ] **Step 7: PRIVACY.md:25.** "Each request contains only the address, the app's name and version (`Notae/0.13.0`, not your device model), a fixed app key that is the same in every copy of Notae (it identifies the app, not you), and the version markers…". Keep the rest.

- [ ] **Step 8: Device check** (debug build with `~/.gradle/gradle.properties` set, after Task 1): link `czyz.icu/nutki` downloads and Check now reports up to date; then temporarily build with an empty key (`-PnotaeLibraryKey=`): still works (UA transition). Both on the tablet emulator per `notae-ui-verify` is not needed (no UI change); one emulator run is enough.

- [ ] **Step 9: Commit.**

```bash
git add apps/notae-android/app/build.gradle.kts apps/notae-android/app/src .github/workflows/release.yml docs/android-release.md PRIVACY.md
git commit -m "feat(link): send the library key with every link request"
```

  The key reaches users with the next Android release (`notae-release`); add a CHANGELOG line then.

### Task 4: app.notae.c2yz.com — DNS, container, route (apex + bastion + Cloudflare, server) — DONE 2026-12-06

**Files:**
- apex: Modify `/var/named/zone.c2yz.com`
- bastion: Create `~containers/.config/containers/systemd/notae-app/notae-app.container`, dirs `/home/containers/notae-app/{html,nginx}`; Modify `~containers/traefik/config/sites.yaml`
- Cloudflare: one A record (maintainer, in the panel)

**Interfaces:**
- Produces: container `notae-app` on `127.0.0.1:41270`, bind mounts `/home/containers/notae-app/html` → `/usr/share/nginx/html` (ro) and `/home/containers/notae-app/nginx/default.conf` → `/etc/nginx/conf.d/default.conf` (ro); Traefik router/service `notae-app`. Task 5 deploys into these paths.

- [ ] **Step 1: Survey.** Read `nginx/nginx.container` (generated from compose) and `files/files.container` (hand-written) on bastion as root; copy their label option, `Restart`, `RestartSec`, `TimeoutStartSec`, `HealthCmd`, `Notify`, `AutoUpdate`, `[Install]`. Confirm 41270 is still free (`ss -ltn`). On apex, `dig @10.35.0.1 app.notae.c2yz.com` → NXDOMAIN still.

- [ ] **Step 2: BIND (apex, sudo).** Back up `zone.c2yz.com.bak-20261205-notae-app`; add `app.notae IN A 10.35.0.5` next to the other bastion records; bump the serial (bare number line, `YYYYMMDDNN`); `named-checkzone c2yz.com /var/named/zone.c2yz.com` → OK; `rndc reload c2yz.com`; `dig @10.35.0.1 +short app.notae.c2yz.com` → `10.35.0.5`; `dig @10.35.0.1 +short notae.c2yz.com` still → `ergo35.github.io.` (the CNAME beside the child is fine).

- [ ] **Step 3: Cloudflare (maintainer).** A record `app.notae` → `89.168.90.251`, **DNS only** (decision A1). Verify `dig +short app.notae.c2yz.com @1.1.1.1` → `89.168.90.251`.

- [ ] **Step 4: Quadlet** `notae-app/notae-app.container` (owner containers; adjust options to match Step 1):

```ini
[Unit]
Description=app.notae.c2yz.com (Notae web app, static)

[Container]
ContainerName=notae-app
Image=docker.io/library/nginx:latest
AutoUpdate=registry
PublishPort=127.0.0.1:41270:80
Volume=/home/containers/notae-app/html:/usr/share/nginx/html:ro<label option as nginx.container>
Volume=/home/containers/notae-app/nginx/default.conf:/etc/nginx/conf.d/default.conf:ro<label option>
HealthCmd=curl -fsS -o /dev/null http://127.0.0.1/
HealthInterval=1m
Notify=healthy

[Service]
Restart=always
RestartSec=10s
TimeoutStartSec=900

[Install]
WantedBy=default.target
```

  Create `html/` (755) and `nginx/` as containers; put Task 5's `default.conf` and the placeholder `index.html` in place first (Task 5 Steps 1–2 produce them; install by hand this once). `systemctl --user daemon-reload && systemctl --user start notae-app.service` → health `healthy`; `curl -sI -H 'Host: app.notae.c2yz.com' http://127.0.0.1:41270/` on bastion → `200`.

- [ ] **Step 5: Traefik route.** Back up `sites.yaml.bak-20261205-notae-app`; add under `routers` and `services` (keep the file's label; check with `ls -Z` against `search.yaml`):

```yaml
    notae-app:
      # app.notae.c2yz.com (2026-12): the Notae web app (PWA), static nginx ~containers/notae-app
      rule: "Host(`app.notae.c2yz.com`)"
      entryPoints:
        - "websecure"
      service: notae-app
      tls:
        certResolver: "production"
        domains:
          - main: "app.notae.c2yz.com"
```

```yaml
    notae-app:
      loadBalancer:
        servers:
          - url: "http://127.0.0.1:41270"
```

- [ ] **Step 6: Verify.** `podman logs --since 5m traefik` → certificate obtained for `app.notae.c2yz.com`, no errors. From forge01 (VPN → 10.35.0.5): `curl -sI https://app.notae.c2yz.com/` → `200`, `strict-transport-security`, `cache-control: no-cache`. Internet path: `curl -sI --resolve app.notae.c2yz.com:443:89.168.90.251 https://app.notae.c2yz.com/` → same; `http://` → 308/301 to https. Codes of c2yz.com, files, ecclesia unchanged.

- [ ] **Step 7: Record** (changelog with backups and checks; `reference/bastion.md` quadlet table row + sites.yaml router row; `reference/topology.md` BIND bastion records + Cloudflare DNS-only list + service catalog row "app.notae | bastion | nginx 41270, Notae web app | → bastion | DNS-only, geo-allow | none"; yadm commit).

**Rollback:** remove the router block (restore backup), `systemctl --user stop notae-app`, move the quadlet dir out of `systemd/` to `~containers/.config/containers/notae-app.disabled-<date>` and daemon-reload (ask before deleting anything), restore the BIND backup + `rndc reload`, maintainer deletes the Cloudflare record.

### Task 5: Deploy script, nginx config, placeholder, Gatus (forge01 + bastion) — DONE 2026-12-06 (cache map keyed on `$status:$uri` so a 404 under /assets is not immutable)

**Files (decision C1, not in any git repo, like c2yz.com's nginx confs):**
- Create: `~/work/c2yz.com/notae-app/deploy.sh`, `~/work/c2yz.com/notae-app/nginx/default.conf`, `~/work/c2yz.com/notae-app/placeholder/index.html`
- bastion: Modify `~containers/gatus/config/config.yaml`

**Interfaces:**
- Consumes: Task 4's paths and container name.
- Produces: `deploy.sh <site-dir> [--dry-run]`; Phase 2 calls it with `apps/notae-web/dist`.

- [ ] **Step 1: `nginx/default.conf`:**

```nginx
# app.notae.c2yz.com: the Notae web app. Vite names files in /assets by content hash, so they are immutable;
# everything else (index.html, sw.js, registerSW.js, manifest.webmanifest, icons) revalidates on every load.
map $uri $cache_control {
    default    "no-cache";
    ~^/assets/ "public, max-age=31536000, immutable";
}
server {
    listen 80 default_server;
    server_tokens off;
    root /usr/share/nginx/html;
    index index.html;

    # Server level only: an add_header inside a location would drop all of these there.
    add_header Cache-Control $cache_control always;
    add_header X-Content-Type-Options "nosniff" always;
    add_header Referrer-Policy "no-referrer" always;
    add_header Content-Security-Policy "frame-ancestors 'none'" always;

    location / {
        try_files $uri $uri/ /index.html;
    }
    location /assets/ {
        try_files $uri =404;
    }
    # mime.types has application/wasm but no webmanifest.
    location ~* \.webmanifest$ {
        types { }
        default_type application/manifest+json;
    }
}
```

  A full CSP (script/worker/connect sources; `connect-src` must allow any `https:` because the library link is typed by the user) belongs to Phase 2, when the app's needs are known.

- [ ] **Step 2: `placeholder/index.html`:** one self-contained page (inline CSS, light/dark via `prefers-color-scheme`, `lang="en"`), title "Notae on the web", text "Notae for the browser is on its way. Until then, Notae runs on Android:", link to `https://notae.c2yz.com/`. No scripts, no service worker, no external assets.

- [ ] **Step 3: `deploy.sh`**, adapted from `~/work/c2yz.com/nginx/deploy.sh` with these differences: argument `<site-dir>` (required) instead of the website repo's `git archive HEAD`; `HOST=bastion.c2yz.com`, `STAGE_DIR=notae-app-deploy`, `LIVE_DIR=/home/containers/notae-app`, `CONTAINER=notae-app`; one conf file (`default.conf`); in `apply.sh` before the rsync: `rm -rf "$live/html.prev" && cp -a "$live/html" "$live/html.prev"` (rollback copy); rsync `--delete --filter='protect assets/**'` (old hashed assets stay for clients on the old service worker); `nginx -t` in a throwaway container mounting `nginx.next/default.conf`; `nginx.prev`; conf rewritten in place with `cat >`; `nginx -s reload`. Smoke test at the end: `curl -fsS -o /dev/null -w '%{http_code}' https://app.notae.c2yz.com/` → `200` and `curl -fsSI https://app.notae.c2yz.com/ | grep -i '^cache-control: no-cache'`. Refuse a `<site-dir>` without `index.html`. `chmod 755` the stage dir (the c2yz.com script's 403 lesson).

- [ ] **Step 4: MIME and cache check in a throwaway container** (nothing live): on bastion as containers, make a probe dir in the containers user's tmp with `index.html`, `sw.js`, `manifest.webmanifest`, `assets/app-abc123.js`, `assets/core-abc123.wasm` (any bytes); `podman run -d --rm --name notae-app-probe -p 127.0.0.1:41279:80` with the new conf and the probe dir; `curl -sI` each path. Expected: `.wasm` → `content-type: application/wasm` + `cache-control: public, max-age=31536000, immutable`; `.webmanifest` → `application/manifest+json` + `no-cache`; `sw.js`, `index.html` → `no-cache`; `/missing/route` → `200` index.html; `/assets/missing.js` → `404`. Then `podman stop notae-app-probe` and delete the probe dir (scratch, no approval needed beyond the task's "go"; say so in the plan you present).

- [ ] **Step 5: Deploy the placeholder:** `./deploy.sh --dry-run placeholder/` (shows the diff), then `./deploy.sh placeholder/`. Expected: `reloaded notae-app`, smoke test `200` + `no-cache`.

- [ ] **Step 6: Old assets survive a deploy.** Deploy a scratch dir with `index.html` + `assets/a-1.js`, then one with `index.html` + `assets/a-2.js`: `https://app.notae.c2yz.com/assets/a-1.js` still `200`. Redeploy `placeholder/`. (Leftover `assets/a-*.js` files are harmless; ask before deleting them by hand.)

- [ ] **Step 7: Gatus.** Back up `config.yaml.bak-20261205-notae-app`; add to the **public** group, copying the c2yz.com endpoint's `interval` and `alerts` exactly:

```yaml
  - name: app.notae.c2yz.com
    group: public
    url: "https://app.notae.c2yz.com/"
    conditions:
      - "[STATUS] == 200"
      - "[CERTIFICATE_EXPIRATION] > 336h"
```

  Gatus reloads on save; `podman logs --since 2m gatus` shows no error; the endpoint turns green on status.c2yz.com.

- [ ] **Step 8: Record** (changelog: deploy script path, placeholder live, Gatus check; `reference/bastion.md`: "Website deploy" section gains the app.notae deploy, Gatus public list gains app.notae; yadm commit).

**Rollback:** in `/home/containers/notae-app`: `rsync -a --delete html.prev/ html/`, `cat nginx.prev/default.conf > nginx/default.conf`, `podman exec notae-app nginx -s reload` (as containers). Gatus: restore backup.

### Task 6: Shlink — no change (verified)

Shlink 5.1.9 already answers the preflight (204, `access-control-allow-origin: *`, echoes `x-notae-key` in `access-control-allow-headers`) and puts `access-control-allow-origin: *` on the 302 (see Survey). No Traefik middleware is needed. What remains is the `Origin: null` hop at files.c2yz.com (decision B, Task 1) and the browser proof (Task 8).

- [ ] **Step 1:** Re-run the two curls from the Survey before Task 8 (a Shlink update could change this); expected unchanged. If a future Shlink drops CORS, the fallback is a bastion Traefik `headers` middleware on a `czyz.icu` router limited to `Path(`/nutki`) || Path(`/nutki-nightly`)` with `accessControlAllowOriginList: [https://app.notae.c2yz.com]`, `accessControlAllowHeaders: [X-Notae-Key, Range, If-Range, If-None-Match, If-Modified-Since]`, `accessControlAllowMethods: [GET, HEAD, OPTIONS]` (Traefik's headers middleware answers preflights itself); not built now.
- [ ] **Step 2:** Record in `reference/bastion.md` Shlink row: "redirects carry ACAO *, preflight 204 (verified 2026-12-05)"; `[doc]` changelog line; yadm commit.

### Task 7: README / site link to the web app (repo; decision F)

**Files:** Modify `README.md` (the link row under the badges, lines 17–23), `.github/pages/default.html` (footer).

- [ ] **Step 1:** Add `[Open Notae in your browser](https://app.notae.c2yz.com) ·` as the first item of the README's link row, and `<a href="https://app.notae.c2yz.com">Open Notae in your browser</a> ·` first in the layout footer. Leave the tagline and badges alone (ADR 0006 and the README rewrite for "Android only" are Phase 2/5 work).
- [ ] **Step 2:** `scripts/pages-site.sh /tmp/claude-site && grep -c 'app.notae.c2yz.com' /tmp/claude-site/index.md` → `1` (absolute https links pass through `adapt()` untouched); delete the scratch dir.
- [ ] **Step 3:** Commit `docs(readme): link the web app`. Pages redeploys on push (`pages.yml` watches README.md and `.github/pages/**`).

### Task 8: End-to-end check when Phase 2's app is deployed (browser + server read-only)

- [ ] **Step 1:** Deploy the first real build: `~/work/c2yz.com/notae-app/deploy.sh <notae>/apps/notae-web/dist`.
- [ ] **Step 2:** In desktop Chrome (chrome-devtools MCP) and Safari on an iPhone: open `https://app.notae.c2yz.com`, type `czyz.icu/nutki`. In the network panel: preflight to czyz.icu 204, GET 302, preflight to files.c2yz.com 204 (note the `Origin` header it sent: `null` confirms the tainted-origin finding), GET 200 with `content-length` (with D1), later Check now → 304 or a 206 tail range. With B2: the short link fails; the app must show the "type the files.c2yz.com address" message.
- [ ] **Step 3:** Response headers: `.wasm` `application/wasm` and immutable; `index.html`, `sw.js`, `manifest.webmanifest` `no-cache`; no request to any other host.
- [ ] **Step 4:** Record the result (B confirmed or changed) in the infra changelog (`[doc]`) and this plan's Survey table.

### Task 9: End the User-Agent transition (bastion, server; maintainer decides when)

Precondition: an Android release with the key (Task 3) has been out long enough; the maintainer says when.

- [ ] **Step 1: Evidence for the decision.** On bastion as root, count `Notae/<version>` User-Agents on `files.c2yz.com` in the Traefik JSON access log (path from `traefik.container`'s log mount; fields `RequestHost`, `request_User-Agent`, `time`) over the last 14 days, by version. Versions older than the first release with the key that still appear are installs that will stop updating. Present the counts.
- [ ] **Step 2:** Back up `default.conf.bak-<date>-ua-end`; delete the `$notae_ua` map and the `"$notae_key$notae_ua"` map; change `if ($notae = 0)` to `if ($notae_key = 0)`; update the header comment ("only with the X-Notae-Key header").
- [ ] **Step 3:** `nginx -t` in a throwaway container (Task 1 Step 6), then reload (no new mount: `podman exec files nginx -s reload` as containers).
- [ ] **Step 4:** Verify: old UA without key → `404 acao=…`; key (Task 1 Step 9 script) → 206/304; preflight 204.
- [ ] **Step 5:** Record (changelog, `reference/bastion.md`, `reference/topology.md` files row "key only"; tick the open item), yadm commit. Optional repo follow-up: PRIVACY.md stays correct (the UA is still sent).

**Rollback:** restore the backup with `cat >`, reload.

## Rollout order

1. Task 0 (decisions, Vaultwarden, GitHub secret, local property).
2. Task 1 (files key + transition + CORS): safe first, because every installed Android version keeps working through the UA rule.
3. Task 2 (if D1), any time after.
4. Task 3 (Android sends the key) → ships in the next Android release; can run in parallel with 4–5.
5. Tasks 4–5 (app.notae host + placeholder + Gatus), any time; independent of 1–3.
6. Task 6 (re-check Shlink) right before Task 8.
7. Phase 2 ships → Task 8 (browser end-to-end) → Task 7 (README link, with F1).
8. Task 9 when the maintainer decides (after the keyed Android release has reached the schola: Play Alpha + GitHub APK).

## Not verified in this survey (re-check while executing)

- Quadlet option syntax of `files.container` / `nginx.container`, Gatus config layout, Traefik access-log path, BIND zone contents: no sudo on bastion/apex during the survey.
- Cloudflare's edge certificate coverage of `app.notae.c2yz.com` (documented limitation; the panel shows a warning on proxied multi-level names).
- `Origin: null` after the Shlink redirect: Fetch standard behaviour, confirmed only in Task 8.
- Whether Traefik's compress middleware weakens the ETag of compressed responses (irrelevant after D1; with D2 the web app must fall back to `Last-Modified` for `If-Range`, as Android already does for `W/` ETags).
