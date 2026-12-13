# Auto-Deployment Setup Guide (GitHub Actions -> GHCR -> Linux VPS)

The repository includes an automated CI/CD pipeline in [`.github/workflows/ci-cd.yml`](.github/workflows/ci-cd.yml) paired with [`docker-compose.prod.yaml`](docker-compose.prod.yaml).

## Pipeline Flow

1. **Pull Requests to `main`**: Runs `./gradlew test --no-daemon` on Java 25.
2. **Push to `main` (or manual dispatch)**:
   - Runs the full Gradle test suite.
   - Builds the multi-stage Docker image and pushes it to GitHub Container Registry (`ghcr.io/<owner>/<repo>:latest` and `:sha-<commit>`).
   - If `VPS_HOST`, `VPS_USER`, and `VPS_SSH_KEY` are configured in GitHub Secrets, copies `docker-compose.prod.yaml` to your VPS, pulls the new image, restarts the stack, verifies `GET /actuator/health`, and prunes dangling images.
   - If those secrets are not configured yet, the deploy step skips cleanly with a notice instead of failing the workflow.

---

## 1. One-Time VPS Preparation

Install Docker & Docker Compose plugin on your Linux VPS, then create the deploy folder (defaults to `~/engineerbiz`, or any custom path set in `VPS_DEPLOY_PATH`) and `.env` file:

```bash
mkdir -p ~/engineerbiz
cd ~/engineerbiz
```

Create `~/engineerbiz/.env` (based on `.env.example`):

```env
SERVER_PORT=8080
SPRING_PROFILES_ACTIVE=prod
POSTGRES_DB=engineerbiz_db
POSTGRES_USER=engineerbiz_user
POSTGRES_PASSWORD=<strong-db-password>
JWT_SECRET=<generate-with-openssl-rand-hex-32>
JWT_ACCESS_EXPIRATION_MS=900000
JWT_REFRESH_EXPIRATION_MS=604800000
CORS_ALLOWED_ORIGINS=https://your-frontend-domain.com
SWAGGER_PUBLIC_ENABLED=false
MINIO_ROOT_USER=<minio-admin>
MINIO_ROOT_PASSWORD=<strong-minio-password>
MINIO_PUBLIC_ENDPOINT=https://storage.your-domain.com
MINIO_BUCKET=engineerbiz-files
```

Lock down file permissions:

```bash
chmod 600 ~/engineerbiz/.env
```

---

## 2. Configure GitHub Repository Secrets

In GitHub, go to **Settings -> Secrets and variables -> Actions -> New repository secret** (or add them under **Settings -> Environments -> `production`**):

| Secret Name | Required | Description |
| --- | --- | --- |
| `VPS_HOST` | Yes | Public IP address or domain of your Linux VPS |
| `VPS_USER` | Yes | SSH user on the VPS (must have Docker access) |
| `VPS_SSH_KEY` | Yes | Private SSH key (PEM / OpenSSH format) matching `~/.ssh/authorized_keys` on the VPS |
| `VPS_PORT` | No | SSH port (defaults to `22`) |
| `VPS_DEPLOY_PATH` | No | Directory on VPS containing `.env` (defaults to `~/engineerbiz`) |
| `GHCR_TOKEN` | No | GitHub PAT with `read:packages` scope (needed only if your GHCR package is private and `GITHUB_TOKEN` cannot pull from VPS) |
