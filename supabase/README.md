# Supabase (Unison accounts)

Project `oyoweptpwkgniigkcdbh` (Unison, region eu-west-3 / Paris).

## Migrations

```sh
supabase link --project-ref oyoweptpwkgniigkcdbh
supabase migration new <name>      # never hand-name the file
supabase db push                   # applies the migrations not yet recorded on the project
supabase migration list            # local vs remote
```

`20261211000000_accounts_sync.sql` was first run by hand in the SQL editor, so it has to be marked as applied once
before the first `db push`: `supabase migration repair --status applied 20261211000000`.

Every table in `public` has RLS with an owner-only policy. Helper tables and `security definer` functions that the
API must not reach live in the `private` schema.

## Auth settings (dashboard / Management API, not in a `config.toml`)

There is deliberately no `config.toml`: `supabase config push` would reset every setting it does not list.

| Setting | Value |
| --- | --- |
| Site URL | `https://unison.lthb.fr` |
| Redirect URLs | `https://unison.lthb.fr/auth/**` |
| Email confirmation | on |
| SMTP | `mail.lthb.fr:465`, user and sender `unison@lthb.fr`, name "Unison" (password only in the dashboard) |
| Email rate limit | 60 / hour |
| Templates | "Confirm signup" and "Reset password", French then English, source in `supabase/templates/` (paste into the dashboard or send through the Management API). The live ones are the plain text versions (`confirm-signup.html`, `recovery.html`): HTML-only mail with styling and little text landed in Gmail's spam. The designed versions are kept as `*.styled.html`. Subjects: `Confirme ton compte Unison` and `Nouveau mot de passe Unison`. Links stay on our own domain: `{{ .SiteURL }}/auth/confirm/?token_hash={{ .TokenHash }}&type=signup` and `{{ .SiteURL }}/auth/reset/?token_hash={{ .TokenHash }}&type=recovery`; the page exchanges the token with `POST /auth/v1/verify`. Deploy the site **before** switching the templates. |

Confirmation links land on `https://unison.lthb.fr/auth/confirm/` (the `site/` directory of this repository), which hands
the session to the Android app. The privacy policy the app links to is `https://unison.lthb.fr/confidentialite/`.
