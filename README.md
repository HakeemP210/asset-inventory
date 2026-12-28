# IT Asset Inventory

![Stack](https://img.shields.io/badge/stack-Java%2021%20%7C%20Spring%20Boot%204-183A61)
![Database](https://img.shields.io/badge/database-PostgreSQL%2018-3765A0)
![Runtime](https://img.shields.io/badge/runtime-Kubernetes%20(kind)%20%7C%20Envoy%20Gateway-557C94)
![TLS](https://img.shields.io/badge/TLS%201.3-post--quantum%20(X25519MLKEM768)-2E7D4F)
![CI](https://github.com/HakeemP210/asset-inventory/actions/workflows/ci-cd.yml/badge.svg)

I built this to learn how a real web app gets built, split up, secured, and shipped. It's an IT asset inventory where you log devices with their warranty and patch dates, assign them to employees, and anything that hasn't been patched in 30 days gets flagged as overdue. The app is small on purpose. The real project is everything around it.

**v1** was a single WildFly app (a monolith) deployed on AWS with a pull-based CI/CD (Continuous Integration/Continuous Deployment) pipeline. **v2** splits it into Spring Boot microservices that each own their own database. It now runs on Kubernetes behind an Envoy Gateway front door, with HTTPS on port 443, TLS 1.3 only, and post-quantum key exchange.

## Architecture at a Glance

```mermaid
flowchart LR
    USER["Browser"] -- "HTTPS :443<br/>TLS 1.3 + X25519MLKEM768" --> GW["Envoy Gateway<br/>(front door)"]
    USER -. "HTTP :80 → 301 to HTTPS" .-> GW
    GW -- "/" --> FE["frontend<br/>(nginx)"]
    GW -- "/api/assets" --> ASSETS["assets-service<br/>(Spring Boot) x2"]
    GW -- "/api/employees" --> EMP["employees-service<br/>(Spring Boot) x2"]
    ASSETS --> ADB[("assets-db<br/>PostgreSQL")]
    EMP --> EDB[("employees-db<br/>PostgreSQL")]
    ASSETS -. "does this employee exist?" .-> EMP
```

The browser only ever talks to Envoy. Envoy decrypts the HTTPS traffic and sends each request to the right service by its path. Everything else in the cluster is private, and a NetworkPolicy (a firewall for pods) blocks every connection the app doesn't need.

| Component | Port (internal) | Copies | Job |
|---|---|---|---|
| Envoy Gateway | 80, 443 | 1 | HTTPS, the HTTP redirect, routing, security headers |
| `frontend` | 8080 | 2 | Serves the web page |
| `assets-service` | 8081 | 2 | Devices: list, add, delete, assign to an employee |
| `employees-service` | 8082 | 2 | Employees: list, look up one, add, delete |
| `assets-db`, `employees-db` | 5432 | 1 each | PostgreSQL with its own storage volume |

## Run It on Kubernetes

You need Docker, [kind](https://kind.sigs.k8s.io/), kubectl, and Helm. My setup is in my [dev-box](https://github.com/HakeemP210/dev-box) repo.

```bash
git clone https://github.com/HakeemP210/asset-inventory.git
cd asset-inventory

# 1. Build the images and create the cluster
docker build -t assets-service:0.1.0 services/assets
docker build -t employees-service:0.1.0 services/employees
docker build -t frontend-service:0.2.0 services/frontend
kind create cluster --config k8s/kind-config.yaml
kubectl create namespace asset-inventory
kubectl config set-context --current --namespace=asset-inventory
kind load docker-image assets-service:0.1.0 employees-service:0.1.0 frontend-service:0.2.0 --name asset-inventory

# 2. Database passwords: random, created inside the cluster, never written to a file
kubectl create secret generic assets-db --from-literal=password="$(openssl rand -hex 24)"
kubectl create secret generic employees-db --from-literal=password="$(openssl rand -hex 24)"

# 3. Install Envoy Gateway and cert-manager
helm install eg oci://docker.io/envoyproxy/gateway-helm --version v1.10.1 -n envoy-gateway-system --create-namespace
helm install cert-manager oci://quay.io/jetstack/charts/cert-manager --version v1.22.0 --namespace cert-manager --create-namespace --set crds.enabled=true
kubectl wait --timeout=5m -n envoy-gateway-system deployment/envoy-gateway --for=condition=Available
kubectl wait --timeout=5m -n cert-manager deployment --all --for=condition=Available

# 4. Deploy everything
kubectl apply -f k8s/tls.yaml
kubectl apply -f k8s/employees/ -f k8s/assets/ -f k8s/frontend/ -f k8s/gateway.yaml -f k8s/network-policies.yaml
kubectl get pods -w      # wait until all 8 pods show 1/1 Running, then Ctrl+C
```

Then open **https://localhost**. The browser will warn about the certificate, because it comes from a private lab CA (Certificate Authority) that only this cluster knows. That's expected. To check from the command line with the CA:

```bash
kubectl get secret -n cert-manager lab-root-ca -o jsonpath='{.data.ca\.crt}' | base64 -d > lab-ca.crt
curl --cacert lab-ca.crt https://localhost/api/assets
```

**Quick run without Kubernetes:** `compose.yaml` still runs the app with Docker Compose on http://localhost:8080. Put `ASSETS_DB_PASSWORD` and `EMPLOYEES_DB_PASSWORD` in a `.env` file (it's gitignored), then run `docker compose up -d --build`.

## HTTPS, TLS 1.3, and Post-Quantum

A cloud engineer I know pointed out that production sites need HTTPS on 443, that teams are phasing out TLS 1.2, and that recent breaches are pushing teams toward post-quantum encryption. Here's how this version handles each one:

| Requirement | How it's done | Proof |
|---|---|---|
| HTTPS on 443 | Envoy Gateway's HTTPS listener. Port 80 only answers with a 301 redirect to `https://`. | `curl -I http://localhost` → `301`, `location: https://localhost/` |
| TLS 1.3 only | A `ClientTrafficPolicy` with `minVersion: "1.3"` | `openssl s_client -tls1_2` → `alert protocol version` |
| Post-quantum key exchange | `ecdhCurves: [X25519MLKEM768, X25519, P-256]`. X25519MLKEM768 is a hybrid of classic X25519 and ML-KEM-768 (NIST FIPS 203). An attacker has to break both. | `openssl s_client` → `Negotiated TLS1.3 group: X25519MLKEM768`. Chrome shows the same. |
| Older clients still work | Classic X25519 and P-256 are listed as fallbacks | `openssl s_client -groups X25519` → TLS 1.3 with `Peer Temp Key: X25519` |
| Short-lived certificates | cert-manager issues a 47-day certificate, renews it 15 days early, and makes a new private key each time | `kubectl get certificate -A` → `READY True` |

**Why post-quantum now:** attackers can record encrypted traffic today and decrypt it later, once quantum computers are strong enough ("harvest now, decrypt later"). Hybrid key exchange protects today's traffic against that.

**Why 47 days:** the CA/Browser Forum voted (Ballot SC-081) to shrink the maximum lifetime of public certificates to 200 days in 2026, 100 days in 2027, and 47 days in 2029. That only works when renewal is automatic, so this setup already uses the 2029 limit.

**Why there's no HSTS header yet:** HSTS (HTTP Strict Transport Security) tells browsers to always use HTTPS for a site. On `localhost` it would force HTTPS for every local project on the same computer, so I'll add it when this runs on a real domain.

## API

All requests go through Envoy on https://localhost.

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

**Built to degrade, not crash.** If employees-service goes down, assets still work. The service-to-service call has a 2-second connect timeout and a 3-second read timeout, so one slow service can't freeze the other. assets-service answers with a clear 503 instead of a 500, and the web page shows "Unavailable" in the Assigned To column instead of breaking.

**Self-healing with no downtime.** Each app runs 2 copies with startup, liveness, and readiness probes. Kubernetes replaces a crashed pod by itself, and rolling updates swap pods one at a time. During 3 test rollouts, a request loop got a 200 every time. The databases stay at 1 copy, because running 2 Postgres pods safely needs replication.

**Gateway API instead of Ingress.** Routing rules are Kubernetes objects (`HTTPRoute`) instead of an nginx config file. ingress-nginx was retired in 2026, and the Gateway API is its replacement.

**Everything rebuilds from Git.** I tested this by deleting the whole cluster, rebuilding it from this repo, and restoring the data from a `pg_dump` backup.

**Replaced piece by piece.** The new services answer the same `/api/assets` path the v1 page already used, so the original page ran on the new backend before I changed a line of it. This is the strangler fig pattern.

## Security Choices

| Layer | Choice | Why |
|---|---|---|
| Front door | HTTPS only, TLS 1.3, post-quantum key exchange | Traffic can't be read or changed on the way, now or later |
| Front door | Security headers on API responses (`nosniff`, `DENY`, `no-referrer`) | Blocks file-type sniffing and clickjacking, and leaks nothing about where you came from |
| Network | Default-deny NetworkPolicy, plus one rule for each path the app uses | If one pod is broken into, it can't reach the others. I tested this with a throwaway "intruder" pod before and after. |
| Pods | Non-root user, read-only filesystem, all Linux capabilities dropped, no privilege escalation, seccomp | Limits what an attacker can do inside a container |
| Pods | No Kubernetes API token mounted | The apps never talk to Kubernetes, so they don't carry its keys |
| Pods | Memory limits and CPU/memory requests | One runaway pod can't starve the rest |
| Secrets | Random passwords generated inside the cluster | No password is ever in a file, in Git, or on screen |
| Images | Small, pinned base images (JRE only, nginx on Alpine) | Fewer packages to attack and patch |
| App | Mass-assignment guard, input validation, page data inserted as text | Blocks overwrites, bad input, and cross-site scripting (XSS) |
| CI | Read-only repo permissions, scanning tools pinned by digest | Least privilege, and a tool image can't be swapped out under the same tag |

### Accepted scanner findings

Trivy reports 0 critical, 0 high, and 0 medium findings. It reports 15 low ones, and I accept these on purpose:

| Check | What it asks for | Why I accept it |
|---|---|---|
| KSV-0011 | A CPU limit on every container | CPU limits throttle the JVM (Java Virtual Machine) and make startup very slow. CPU requests still give each pod its fair share. |
| KSV-0020, KSV-0021 | User and group IDs above 10000 | The containers run as the users their images were built with (999 for Java and Postgres, 101 for nginx), since those users own the app's files. Rebuilding the images with high IDs is on the list. |

## Testing and CI

Every pull request to `main` runs GitHub Actions:

1. **Test assets** and **Test employees** run side by side. Each one runs `./mvnw verify` in its own service folder. That includes Mockito-based web tests and an integration test that starts a real PostgreSQL 18 container with Testcontainers.
2. **Check Kubernetes manifests** runs at the same time. kubeconform checks all 26 objects against the Kubernetes 1.37 schemas, including the Gateway API and cert-manager types, and `-strict` catches misspelled fields. Trivy scans for security misconfigurations and fails the build on anything medium or higher.
3. **Build container images** runs once both test jobs pass and builds all 3 images.

| Service | Tests | What they cover |
|---|---|---|
| assets-service | 9 | Mass-assignment guard, blank tag, duplicate tag (409), delete 404/204, known and unknown employee, employees-service outage (503), app startup |
| employees-service | 6 | Get one (200/404), mass-assignment guard, blank name, delete 404, app startup |

## Known Limitations

These are on the list for later versions:

- **No login yet.** Anyone who can reach the site can add and delete records.
- **Traffic inside the cluster isn't encrypted.** HTTPS ends at Envoy. Mutual TLS (mTLS) between pods would fix this.
- **Only incoming traffic is firewalled.** Pods can still make outgoing connections. Egress NetworkPolicies come next.
- **The certificate comes from a private lab CA**, so browsers warn about it. A real domain would use a public CA like Let's Encrypt through the same cert-manager setup.
- **Images are built locally and copied in with `kind load`.** Phase 5 moves them to GHCR (GitHub Container Registry).
- **One node, and one copy of each database**, with manual `pg_dump` backups.
- **Each service connects as its database's owner account** instead of a lower-privilege user.
- **nginx still has its old `/api` proxy rules.** Envoy routes the API now, and the NetworkPolicy blocks those old paths, so they're unused and can be removed.
- **Small API polish items:** POST returns 200 instead of 201 Created, and 400 responses don't include the error message.

## What's Next

- [x] **v1:** Monolith on AWS with a pull-based CI/CD pipeline
- [x] Containerize the monolith with Docker and Docker Compose
- [x] Split it into Spring Boot microservices (assets, employees, front end), each with its own database
- [x] Run it on a local Kubernetes cluster (kind) with Gateway API, self-healing, and rolling updates
- [x] Harden it: HTTPS with TLS 1.3 and post-quantum key exchange, NetworkPolicy, locked-down pods, in-cluster secrets
- [ ] Move CI/CD to container images in GHCR and deploy with Argo CD (GitOps)
- [ ] Add login, mTLS between services, and egress NetworkPolicies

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
| `k8s/kind-config.yaml` | The kind cluster: 1 node, ports 80 and 443 |
| `k8s/assets/`, `k8s/employees/` | Each service's Deployment and Service, plus its database StatefulSet |
| `k8s/frontend/` | The nginx frontend's Deployment and Service |
| `k8s/gateway.yaml` | Envoy Gateway: HTTPS listener, TLS 1.3 policy, HTTP redirect, routes, security headers |
| `k8s/tls.yaml` | cert-manager: the lab root CA and the 47-day `localhost` certificate |
| `k8s/network-policies.yaml` | Default deny, plus the 5 allowed paths |
| `services/assets/`, `services/employees/` | Each service's code, Flyway migrations, tests, and Dockerfile |
| `services/frontend/` | nginx config template, web page, Dockerfile |
| `compose.yaml` | The quick local run with Docker Compose |
| `.github/workflows/ci-cd.yml` | Tests each service, checks the manifests, builds the images |
| `docs/v1/` | v1 write-ups, plus its server-side deploy script and systemd timer |