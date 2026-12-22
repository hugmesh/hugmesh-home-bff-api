# hugmesh-home-bff-api

The backend for the **home and building management** option of a HugMesh domain. It sits between the building app (`hugmesh-home-ui`) and Home Assistant, and it is the only thing that talks to Home Assistant.

The design is in `docs/HOME-BUILDING.md` of `hugmesh-generator`.

```
browser or wall terminal -> gateway /bff/home/** -> this BFF -> Home Assistant
```

## What it does

- **Signs people in the mesh's way.** It is an OAuth2 resource server for Casdoor tokens, like every HugMesh BFF.
- **Decides which rooms a person may use.** A person's rooms are Casdoor groups, read from the `groups` claim of their token on every request, so removing someone from a room takes effect at once:
  - `home--<building>--<room>` grants one room.
  - `home--<building>` grants every room of a building.
  - Slugs use lowercase letters, digits and single hyphens. Anything else is ignored.
  - ADMIN and SUPERADMIN see every room of their domain.
- **Keeps buildings.** Home Assistant has rooms (areas) and floors but no buildings or postal addresses, so this service stores them in its own `building` table.

## Roles

| Role | May |
|---|---|
| `ROLE_HOME` | use the app for the rooms they are given |
| `ROLE_HOME_MANAGER` | manage the buildings they look after |
| `ROLE_HOME_CAMERA` | open camera feeds |
| `ROLE_HOME_KIOSK` | a wall terminal's own account, one room |

## API

`GET /bff/home/me` returns the person's home roles, whether they see every room, and the buildings and rooms they were granted.

`GET /bff/home/rooms` returns the rooms the person may use, read from Home Assistant and cut down by their access. A room is a Home Assistant area; it belongs to a building through a `building_<slug>` label on the area (for example `building_main_house`), and its access slug is the area id with underscores turned into hyphens (`living_room` is `living-room`). A room with no building label is shown only to admins and superadmins, because no group could grant it. More endpoints (buildings, rooms, devices, scenes, kiosks) follow the plan in the design.

## Configuration

| Setting | Environment variable | Default |
|---|---|---|
| Home Assistant address | `HOME_ASSISTANT_URL` | the in-cluster service |
| Home Assistant token | `HOME_ASSISTANT_TOKEN` | none: without it the BFF starts and answers 503 where it needs Home Assistant |
| Groups claim name | `HOME_GROUPS_CLAIM` | `groups` |
| Casdoor issuer and keys | `CASDOOR_ISSUER_URI`, `CASDOOR_JWKS_URI` | the mesh's Casdoor |
| Database | `SPRING_R2DBC_URL`, `SPRING_LIQUIBASE_URL` | the in-cluster database |

The Home Assistant token is given by reference from a cluster secret. It is never in an image, a config map or a log.

## Build and test

```
./mvnw test
```

Spring Boot, Java 25, WebFlux, R2DBC and Liquibase, on the `hugmesh-parent` build. The Docker image is built by `Dockerfile`; the release workflow is in `.github/workflows/release.yml`.

## Status

Second slice: Home Assistant is read for rooms (through its template endpoint, because its REST API has no area endpoint). Buildings API, devices, scenes and cameras follow.
