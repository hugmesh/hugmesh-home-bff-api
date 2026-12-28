# hugmesh-home-bff-api

The backend for the **home and building management** option of a HugMesh domain. It sits between the building app (`hugmesh-home-ui`) and Home Assistant, and it is the only thing that talks to Home Assistant.

The design is in `docs/HOME-BUILDING.md` of `hugmesh-generator`.

```
browser or wall terminal -> gateway /bff/home/** -> this BFF -> Home Assistant
```

## What it does

- **Signs people in the mesh's way.** It is an OAuth2 resource server for Casdoor tokens, like every HugMesh BFF.
- **Decides which rooms a person may use.** A person's rooms are Casdoor groups, read from Casdoor on every request with the person's own token, so removing someone from a room takes effect at once. If Casdoor cannot be reached the answer is 503, never an older list:
  - `home--<building>--<room>` grants one room.
  - `home--<building>` grants every room of a building.
  - Slugs use lowercase letters, digits and single hyphens. Anything else is ignored.
  - One deployment serves one domain (`HOME_DOMAIN`), because it fronts one Home Assistant. Its ADMIN sees every room; SUPERADMIN does too, from any domain. People of another domain are refused.
- **Keeps buildings.** Home Assistant has rooms (areas) and floors but no buildings or postal addresses, so this service stores each building's name and address in its own `building` table, one set per domain.

## Roles

| Role | May |
|---|---|
| `ROLE_HOME` | use the app for the rooms they are given |
| `ROLE_HOME_MANAGER` | manage the buildings they look after: put people in and out of single rooms |
| `ROLE_HOME_CAMERA` | open camera feeds (and read their own access from `/bff/home/me`) |
| `ROLE_HOME_KIOSK` | a wall terminal's own account, one room |

## API

`GET /bff/home/me` returns the person's home roles, whether they see every room, and the buildings and rooms they were granted.

`GET /bff/home/rooms` returns the rooms the person may use, read from Home Assistant and cut down by their access. A room is a Home Assistant area; it belongs to a building through a `building_<slug>` label on the area (for example `building_main_house`), and its access slug is the area id with underscores turned into hyphens (`living_room` is `living-room`). A room with no building label, or with more than one, is shown only to admins and superadmins, because no group could grant it.

`GET /bff/home/buildings` returns the same rooms building by building, with each building's name and postal address and its rooms floor by floor (Home Assistant's floors, with their names). A building is listed when the person can use a room in it or holds the whole building; an administrator sees every building, including one described here whose rooms are not labelled yet. Rooms in no building are listed under `unassigned`, for administrators only. A building that has rooms in Home Assistant but no name or address here yet has `described: false` and its slug as its name.

A room is in one building, through its one `building_<slug>` label, so a device or camera added later belongs to that building through its room.

| Call | Who | Does |
|---|---|---|
| `PUT /bff/home/manager/buildings/{building}` with `{"name": ..., "address": ...}` | a manager, for the buildings they look after; an administrator, for any | names the building and gives its postal address (lines kept); saving again changes them. An empty address is none |
| `DELETE /bff/home/admin/buildings/{building}` | an administrator | forgets the name and address. The rooms keep their label in Home Assistant and the people keep their groups |

`/bff/home/manager/**` is behind the room access screen, for a building manager (their buildings) and an administrator (every building):

| Call | Does |
|---|---|
| `GET /buildings` | the buildings and rooms the caller may manage, and for an administrator the rooms that have no building label yet |
| `GET /buildings/{building}/rooms/{room}/people`, `GET /buildings/{building}/people` | who can use the room, or who holds the whole building; each with whether a role of theirs opens the app at all |
| `PUT` and `DELETE` `.../people/{username}` | let someone in, or take them out; a whole building is for administrators only |
| `GET /people?q=` | usernames that contain the typed text |

This service holds no Casdoor credential. It passes each change on to the admin BFF (`/bff/home-access/**`) with the caller's own token, and the admin BFF checks the caller again before it writes the Casdoor group. More endpoints (devices, scenes, kiosks) follow the plan in the design.

### The domain the app belongs to

A mesh runs one Home Assistant, so the building app belongs to one domain. Every endpoint above answers only when the request arrived at that domain's address or a name under it (`X-Forwarded-Host`, else `Host`); anywhere else it answers 403 "Home and building management is not switched on for this domain." This picks where the app is offered. Roles and room groups still decide who may use what.

| Endpoint | Who | What |
|---|---|---|
| `GET /bff/home/admin/settings` | an administrator | `{"hostDomain": ..., "signInDomain": ..., "canChange": ...}`. `hostDomain` null means every domain |
| `PUT /bff/home/admin/settings/host-domain` with `{"hostDomain": ...}` | a superadmin | chooses the domain; empty or null means every domain |

The build's choice (`HOME_HOST_DOMAIN`, from `--home-domain`) is stored once, at the first start, when nothing is stored yet. A later start never overwrites a superadmin's choice. Each replica reads the setting at most every 30 seconds.

## Configuration

| Setting | Environment variable | Default |
|---|---|---|
| Home Assistant address | `HOME_ASSISTANT_URL` | the in-cluster service |
| Home Assistant token | `HOME_ASSISTANT_TOKEN` | none: without it the BFF starts and answers 503 where it needs Home Assistant. Must be a Home Assistant administrator's token, because the template endpoint is admin-only |
| Casdoor address for reading a person's groups | `CASDOOR_ACCOUNT_BASE_URL` | the in-cluster service |
| Admin BFF address, for changing who can use a room | `ADMIN_BFF_BASE_URL` | the in-cluster service |
| Present this service's certificate to other HugMesh services | `HUGMESH_MTLS_CLIENT_ENABLED` | off; on in the cluster, with the same stores as the server side |
| Casdoor issuer and keys | `CASDOOR_ISSUER_URI`, `CASDOOR_JWKS_URI` | the mesh's Casdoor |
| The one domain whose people are served; others get 403 | `HOME_DOMAIN` | `default`, the platform's own |
| The domain whose addresses the app answers on, stored once at the first start; then a superadmin changes it in the admin console | `HOME_HOST_DOMAIN` | empty, every domain |
| Database | `SPRING_R2DBC_URL`, `SPRING_LIQUIBASE_URL` | the in-cluster database |

The Home Assistant token is given by reference from a cluster secret. It is never in an image, a config map or a log.

## Build and test

```
./mvnw test
```

Spring Boot, Java 25, WebFlux, R2DBC and Liquibase, on the `hugmesh-parent` build. The Docker image is built by `Dockerfile`; the release workflow is in `.github/workflows/release.yml`.

## Status

Home Assistant is read for rooms and floors (through its template endpoint, because its REST API has no area endpoint), room access can be managed, and buildings have names and postal addresses. Devices, scenes and cameras follow.
