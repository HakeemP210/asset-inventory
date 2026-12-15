# IT Asset Inventory

![Stack](https://img.shields.io/badge/stack-Java%2021%20%7C%20Spring%20Boot%204-183A61)
![Database](https://img.shields.io/badge/database-PostgreSQL%2018-3765A0)
![Runtime](https://img.shields.io/badge/runtime-Docker%20Compose%20%7C%20nginx-557C94)
![Status](https://img.shields.io/badge/v2%20microservices-in%20progress-B38F00)
![CI](https://github.com/HakeemP210/asset-inventory/actions/workflows/ci-cd.yml/badge.svg)

I built this to learn how a real web app gets built, split up, secured, and shipped. It's an IT asset inventory where you log devices with their warranty and patch dates, assign them to employees, and anything that hasn't been patched in 30 days gets flagged as overdue. The app is small on purpose. The real project is everything around it.

**v1** was a single WildFly app (a monolith) deployed on AWS with a pull-based CI/CD (Continuous Integration/Continuous Deployment) pipeline. **v2**, this version, splits it into Spring Boot microservices that each own their own database, sit behind an nginx front end, and start with one command. Next, v2 moves onto Kubernetes.

## Architecture at a Glance

```mermaid
flowchart LR
    USER["Browser"] --> NGINX["nginx<br/>(front end)"]
    NGINX -- "/api/assets" --> ASSETS["assets-service<br/>(Spring Boot)"]
    NGINX -- "/api/employees" --> EMP["employees-service<br/>(Spring Boot)"]
    ASSETS --> ADB[("assets-db<br/>PostgreSQL")]
    EMP --> EDB[("employees-db<br/>PostgreSQL")]
    ASSETS -. "does this employee exist?" .-> EMP
```

The browser only ever talks to nginx. nginx serves the web page and forwards `/api/assets` and `/api/employees` to the right service. Nothing else gets through, so internal endpoints like `/actuator` aren't reachable from outside. The two services and their databases sit on a private Docker network with no published ports.

| Service | Port (internal) | Database | Job |
|---|---|---|---|
| `frontend` | 8080 | none | Serves the page and routes API calls |
| `assets-service` | 8081 | `assets-db` | Devices: list, add, delete, assign to an employee |
| `employees-service` | 8082 | `employees-db` | Employees: list, look up one, add, delete |

## Run It Locally

You need Docker with the Compose plugin.

```bash
git clone https://github.com/HakeemP210/asset-inventory.git
cd asset-inventory

# Create a .env file with a random password for each database (it's gitignored)
echo "ASSETS_DB_PASSWORD=$(openssl rand -hex 24)" >> .env
echo "EMPLOYEES_DB_PASSWORD=$(openssl rand -hex 24)" >> .env

docker compose up -d --build
docker compose ps        # wait until the services show (healthy)
```

Then open **http://localhost:8080**. Compose starts the databases first, then the services once their databases are healthy, then nginx once both services are healthy.

## API

All requests go through nginx on port 8080.

| Method and path | Success | Errors |
|---|---|---|
| `GET /api/assets` | 200, list sorted by tag | |
| `POST /api/assets` | 200, the saved asset | 400 blank tag or unknown employee, 409 duplicate tag, 503 employees-service down |
| `DELETE /api/assets/{id}` | 204 | 404 |
| `GET /api/employees` | 200, list sorted by name | |
| `GET /api/employees/{id}` | 200, one employee | 404 |
| `POST /api/employees` | 200, the saved employee | 400 blank name |
| `DELETE /api/employees/{id}` | 204 | 404 |

## Design Decisions

**One database per service.** Each service owns its data, so the two can change and deploy on their own. The trade-off is that a foreign key can't reach across two databases. Instead, assets-service calls employees-service's `GET /api/employees/{id}` before it saves an assignment.

**Built to degrade, not crash.** If employees-service goes down, assets still work. The service-to-service call has a 2-second connect timeout and a 3-second read timeout, so one slow service can't freeze the other. assets-service answers with a clear 503 instead of a 500, and the web page shows "Unavailable" in the Assigned To column instead of breaking. Compose doesn't make assets-service wait on employees-service for the same reason.

**Replaced piece by piece.** nginx made the new services answer the same `/api/assets` path the v1 page already used, so the original page ran on the new backend before I changed a line of it. This is the strangler fig pattern.

**Config comes from the environment.** Service addresses and database settings use environment variables with local defaults, so the same code runs in a terminal, in Compose, and next in Kubernetes without edits.

## Security Choices

| Choice | Why |
|---|---|
| Only nginx is published, and only on `127.0.0.1` | The services and databases have no street door |
| Every container runs as a non-root user | Limits the damage if a container is ever broken into |
| Small, pinned base images (JRE only, nginx on Alpine) | Fewer packages to attack and patch. Each service image is about 150 MB, down from about 500 MB for v1. |
| Security headers, `server_tokens off` | Blocks clickjacking and file-type sniffing, and hides the nginx version |
| Mass-assignment guard | A client-supplied `id` is ignored, so a crafted request can't overwrite an existing record |
| Input validation and clear status codes | Bad input gets a 400 and never reaches the database |
| Page data is inserted as text, never as HTML | Blocks cross-site scripting (XSS) |
| Database passwords live in a gitignored `.env` | No secrets in the repo |
| CI runs with read-only repo permissions | Least privilege for the pipeline |

## Testing and CI

Every pull request to `main` runs GitHub Actions:

1. **Test assets** and **Test employees** run side by side. Each one runs `./mvnw verify` in its own service folder. That includes Mockito-based web tests and an integration test that starts a real PostgreSQL 18 container with Testcontainers.
2. **Build container images** runs once both test jobs pass and builds all 3 images.

| Service | Tests | What they cover |
|---|---|---|
| assets-service | 9 | Mass-assignment guard, blank tag, duplicate tag (409), delete 404/204, known and unknown employee, employees-service outage (503), app startup |
| employees-service | 6 | Get one (200/404), mass-assignment guard, blank name, delete 404, app startup |

## Known Limitations

These are on the list for later versions:

- **HTTP only, and no login.** HTTPS and authentication are planned for the Kubernetes version.
- **Each service connects as its database's owner account** instead of a lower-privilege user.
- **Service-to-service calls aren't authenticated.** They only happen on the private network for now.
- **Secrets are plain environment variables** from `.env`. Kubernetes Secrets come next.
- **nginx looks up each service's address once, at startup.** If a service container is recreated, nginx needs a restart. Kubernetes Services fix this with stable addresses.
- **Small API polish items:** POST returns 200 instead of 201 Created, and 400 responses don't include the error message.

## What's Next

- [x] **v1:** Monolith on AWS with a pull-based CI/CD pipeline
- [x] Containerize the monolith with Docker and Docker Compose
- [x] Split it into Spring Boot microservices (assets, employees, front end), each with its own database
- [ ] Run it on a local Kubernetes cluster (kind)
- [ ] Move CI/CD to container images in GHCR (GitHub Container Registry) and deploy with Argo CD
- [ ] Add app hardening (HTTPS, login, secrets) inside Kubernetes

## v1: The Monolith on AWS

v1 was a single WildFly app on a 3-tier AWS network: a load balancer, an EC2 app server, and RDS PostgreSQL in private subnets, with managed secrets and no SSH. GitHub built and tested each change and published a release. The server checked for new releases every 2 minutes, verified the download, deployed it, and rolled back automatically if a smoke test failed. GitHub never held AWS credentials.

The full v1 code is saved under the Git tag [`v1-monolith`](https://github.com/HakeemP210/asset-inventory/tree/v1-monolith), and its write-ups are in [`docs/v1/`](docs/v1/):

| # | Topic | Doc |
|---|---|---|
| 1 | Architecture, network, and tech stack | [`01-architecture.md`](docs/v1/01-architecture.md) |
| 2 | Security design | [`02-security-design.md`](docs/v1/02-security-design.md) |
| 3 | CI/CD pipeline and automatic rollback | [`03-cicd-pipeline.md`](docs/v1/03-cicd-pipeline.md) |
| 4 | Troubleshooting log | [`04-troubleshooting.md`](docs/v1/04-troubleshooting.md) |

## Repo Contents

| Path | What it is |
|---|---|
| `README.md` | You're reading it |
| `compose.yaml` | Runs all 5 containers with health checks |
| `services/assets/` | assets-service: code, Flyway migrations, tests, Dockerfile |
| `services/employees/` | employees-service: code, Flyway migrations, tests, Dockerfile |
| `services/frontend/` | nginx config template, web page, Dockerfile |
| `.github/workflows/ci-cd.yml` | Tests each service and builds the images |
| `docs/v1/` | v1 write-ups, plus its server-side deploy script and systemd timer |