# Pantry household server

Runs next to Home Brain on homebrain, with its own Postgres, network and data folder.

- **API** (port 8090, reached through the tunnel at `pantry.stoneyshome.com`): barcode lookups,
  pictures and shared stock. Every call except `/health` needs an Authentik access token from the
  `pantry-app` provider.
- **Key page** (port 8091, home network only): a one-time form for the Kroger client ID and
  secret. It checks them with Kroger, saves them in `/srv/pantry/files/secrets/kroger.json`
  (readable by the server only) and then closes. Delete that file to open it again.

## Lookups

`GET /lookup/{barcode}` asks, in order, until one knows the product:

1. its own cache (finds kept 90 days; misses retried after 7 days, or after an hour when a source was skipped)
2. Open Food Facts (food, beauty, pet food and other products), about 12 a minute
3. Kroger, once its keys are saved, up to 9,000 a day
4. UPCitemdb's free trial, up to 90 a day and 5 a minute

If the source that knows the product has no photo, the next ones are asked for one. Photos are
downloaded once (public internet addresses only), stored as JPEG up to 1024 px and served at
`/images/{id}`. Credits: Open Food Facts data is ODbL and its photos CC BY-SA.

## Pantries and family groups

Anyone who can sign in to the server through Authentik gets a pantry. `PANTRY_ALLOWED_USERS` names
the owners of the house pantry (`house`); everyone else starts with an empty pantry of their own
(`u:<sign-in name>`) and owns its family group. An owner adds people by their Authentik sign-in
name from the app's Settings (`POST /household/members`, `DELETE /household/members/{name}`); they
are kept in the database, so no restart is needed. Everyone in a group shares that group's
stock, and only its owners change the group.

When someone joins a group, the stock of their own pantry moves into the group's: places with the
same name are folded together, and nothing already in the group changes. Someone taken out of a
group goes back to an empty pantry of their own; what they added stays with the group. A person
can be in one group only, and someone whose own group has people in it can't join another until
they remove them. `GET /me` names the pantry an account uses; a phone that still holds another
one gets 409 on push, or sees the new name on pull, and takes the new pantry in whole.

To pick people instead of typing names, `GET /household/people` (owners only) lists the active
people in Authentik, sign-in name and display name only, service accounts and the built-in
`akadmin` left out; people already in another group are marked `elsewhere`. It reads them
with the token of a read-only service account, `pantry-directory`, which can only view users
(blueprint `deploy/authentik-pantry-directory.yaml`, put in Authentik's custom blueprints folder).
Copy its token `pantry-directory-api` from Authentik into the home-network key page; it is kept in
the data folder's `secrets/`, never in `.env` or the repo. The public sign-in address doesn't
serve Authentik's API, so set `PANTRY_AUTHENTIK_URL` to Authentik's home-network address, and
let this machine reach it on port 443.

## Shared stock

Phones push numbered changes to `POST /sync/push` and read `GET /sync/pull?since=N`.

- `set` changes fields; the last change to reach the server wins, field by field
- `add` changes a count by an amount, so two phones counting at once both count
- `delete` hides a record until an `undelete`; a `set` doesn't bring it back

Each change is applied once per phone, even if it is sent again. `GET /sync/counts` gives the
number of live records per table, so a move can be checked.

## Install or update (on homebrain)

    git clone https://github.com/cstone1983/pantry-app /opt/pantry   # first time
    cd /opt/pantry && git pull
    sudo server/deploy/install.sh <homebrain LAN IP> <authentik username> <contact email>

Backups run nightly at 01:45 to `/srv/pantry/backups` (encrypted with `/etc/pantry/backup.pass`,
kept 14 days). `server/deploy/authentik-pantry.yaml` is the Authentik blueprint for the sign-in.

## Tests

    cd server/api && pip install -r requirements.txt pytest
    PANTRY_TEST_DATABASE_URL=postgresql://... python -m pytest -q tests
