# Azure deployment (Container Apps Job)

The watcher runs in production as a scheduled **Azure Container Apps Job** (`job-posting-watcher`,
every 3 hours, UTC) inside the assistant repo's existing Container Apps environment
(`cae-ai-job-assist` in `rg-job-assist`, `westus2`). This Terraform configuration owns only the
job; the resource group and environment are read via data sources and stay owned by the
assistant repo (`ai-job-app-assist/infra/azure`), so the two states never fight.

Cost target is $0: the environment is Consumption-only (per-second billing against the
subscription's free monthly grant, shared with the assistant backend), the image is on GHCR,
state is in HCP Terraform Free, and the database is Neon free tier.

In the job the watcher runs in integrated mode: `WATCHER_MODE=once`,
`WATCHER_TARGETS_SOURCE=assistant`, `WATCHER_SINKS_ASSISTANT_ENABLED=true`. The email digest is
off unless `email_enabled` is set (see `variables.tf`).

## Who owns what

| Piece | Owner |
|---|---|
| Resource group, Container Apps environment, assistant backend, HMAC secret generation | assistant repo Terraform |
| The watcher job (schedule, env, secrets) | this configuration |
| The running image tag | `.github/workflows/release.yml` (`az containerapp job update`); Terraform ignores it after creation |
| The Neon database | created by hand (below); no Neon provider is used |
| State | HCP Terraform workspace `job-posting-watcher`, Local execution mode |

## One-time manual setup

Do these once, in order. Nothing secret is ever committed; values go into GitHub secrets.

### 1. Neon database (free tier)

1. Create a Neon project (region close to `westus2`, e.g. US West) with a database, e.g.
   `watcher`. The free tier is enough: the watcher stores postings and an outbox, pruned by
   retention.
2. Copy the **direct** connection string — not the pooled (`-pooler`) one. The watcher's run
   lock is a session-level PostgreSQL advisory lock, which transaction pooling breaks.
3. Split it into the three values CI needs. From
   `postgresql://USER:PASSWORD@HOST/watcher?sslmode=require`:
   - `DATABASE_URL` (secret) = `jdbc:postgresql://HOST/watcher?sslmode=require`
   - `DATABASE_USERNAME` (variable) = `USER`
   - `DATABASE_PASSWORD` (secret) = `PASSWORD`

   Flyway creates the schema on the first run; there is nothing to migrate by hand.
   Note: Neon free compute scales to zero when idle, so the first connection of a run may take
   a few seconds to wake. That is expected.

### 2. HCP Terraform workspace

1. In the same HCP Terraform organization as the assistant repo, create workspace
   `job-posting-watcher`.
2. Set its execution mode to **Local** (HCP stores state only; plans/applies run on the GitHub
   runner with Azure OIDC credentials, exactly like the assistant workspace).

### 3. Azure identity for GitHub OIDC

The workflows authenticate to Azure with OIDC — no stored Azure password. Reuse the assistant
repo's app registration or create a new one; either way it needs:

- A role assignment that can manage Container Apps Jobs in `rg-job-assist` (Contributor on the
  resource group is the simple option; it is also what the assistant identity effectively has).
- **Federated credentials** for this repository, one per subject the workflows present:
  - `repo:salmanfs815@11581676/job-posting-watcher@1452203029:ref:refs/heads/main` (release deploy, Terraform plan on `main`)
  - `repo:salmanfs815@11581676/job-posting-watcher@1452203029:pull_request` (Terraform plan on PRs)
  - `repo:salmanfs815@11581676/job-posting-watcher@1452203029:environment:production` (Terraform apply)

  Issuer `https://token.actions.githubusercontent.com`, audience `api://AzureADTokenExchange`.

  The numbers are GitHub's immutable owner and repository IDs, and they must be there: this
  repository's tokens carry the ID form, so a plain `repo:salmanfs815/job-posting-watcher:…`
  subject does not match and `azure/login` fails. For a fork, look the IDs up with
  `gh api repos/OWNER/REPO --jq '"\(.owner.login)@\(.owner.id)/\(.name)@\(.id)"'`.

### 4. GitHub environment, variables and secrets

Create the `production` environment (Settings → Environments) with yourself as required
reviewer. Terraform applies wait for your approval there; the plan to read first is on the run's
summary page. A plan without changes ends the run without asking.

Repository **variables** (Settings → Secrets and variables → Actions → Variables):

| Variable | Value |
|---|---|
| `TF_CLOUD_ORGANIZATION` | your HCP Terraform organization (same as the assistant repo) |
| `TF_WORKSPACE` | optional; defaults to `job-posting-watcher` |
| `ASSISTANT_BASE_URL` | assistant API base URL, `https://…azurecontainerapps.io`, no trailing slash |
| `DATABASE_USERNAME` | Neon user (step 1) |
| `EMAIL_ENABLED` | optional; `true` to also send the digest from Azure |
| `EMAIL_TO`, `EMAIL_FROM`, `SMTP_HOST`, `SMTP_USERNAME` | only if `EMAIL_ENABLED=true` |
| `AZURE_RESOURCE_GROUP`, `CONTAINER_APP_JOB_NAME` | optional overrides for the release workflow; default `rg-job-assist` / `job-posting-watcher` |

Repository **secrets**:

| Secret | Value |
|---|---|
| `TF_API_TOKEN` | HCP Terraform API token (same kind as the assistant repo's) |
| `AZURE_CLIENT_ID` / `AZURE_TENANT_ID` / `AZURE_SUBSCRIPTION_ID` | the OIDC app registration from step 3 |
| `DATABASE_URL` / `DATABASE_PASSWORD` | Neon values (step 1) |
| `ASSISTANT_HMAC_SECRET` | must equal the assistant's `watcher-hmac-secret` Container Apps secret (generated by the assistant repo's Terraform). Read it from the Azure portal (assistant backend → Secrets) or `az containerapp secret show`, and paste it here — never commit it, and never put it in chat/logs. |
| `SMTP_PASSWORD` | only if `EMAIL_ENABLED=true` (a Gmail app password) |

Until these are set, both workflows skip their Azure steps with a notice instead of failing, so
merging this code before the setup is safe.

### 5. GHCR package visibility

The job pulls `ghcr.io/salmanfs815/job-posting-watcher` with no registry credentials, so after
the first release run publishes it, set the package visibility to **public** (GitHub → Packages
→ job-posting-watcher → Package settings), same as the assistant backend image.

## First run

1. Merge to `main`. The release workflow publishes `ghcr.io/salmanfs815/job-posting-watcher:<sha>`
   and `:latest`; its deploy step notices the job does not exist yet and skips.
2. Make the GHCR package public (step 5 above).
3. The Terraform workflow (also on merge to `main`) plans, then waits for your `production`
   approval. Read the plan on the run's summary page first: it should create exactly one resource,
   `azurerm_container_app_job.watcher`, and destroy/replace nothing. The workflow refuses a plan
   that destroys or replaces, and applies nothing if the plan changed after you approved it.
4. Start one execution by hand instead of waiting for the schedule:

   ```bash
   az containerapp job start --name job-posting-watcher --resource-group rg-job-assist
   az containerapp job execution list --name job-posting-watcher --resource-group rg-job-assist -o table
   ```

   There is no Log Analytics workspace, so console logs are not kept. Ask the database instead, in
   Neon's SQL editor:

   ```sql
   select started_at, exit_status, targets_succeeded, targets_failed,
          postings_created, outbox_delivered, outbox_failed, error
   from run order by started_at desc limit 5;
   ```

   A good first run is `SUCCEEDED`: Flyway migrated the database, the targets came from the assistant,
   and the postings were pushed back. If the assistant has no watch targets yet, the counts are all 0.
   `FAILED` with an `error` means that the process stopped before the run began. An execution that
   failed and left no row could not reach the database: check the connection secrets.

After that, every merge to `main` publishes a new image and points the job at it; the next
scheduled execution picks it up. Updating the job does not start an execution.

## Changing things later

- **Schedule / timeout / retries / size**: variables in `variables.tf`, applied via PR plan +
  approved apply. The cron is five-field UTC (`0 */3 * * *` = every 3 hours).
- **Secrets**: rotate in GitHub secrets, then re-run the Terraform workflow
  (workflow_dispatch) so the job's Container Apps secrets are updated. Rotating the HMAC secret
  means rotating it in the assistant repo too — both sides must match.
- **Deleting the job**: `prevent_destroy` blocks it in Terraform on purpose. Remove that block
  in a PR if you ever really mean it.
- **Local checks** (no credentials needed):

  ```bash
  cd infra/azure
  terraform fmt -check -recursive
  terraform init -backend=false
  terraform validate
  terraform test   # mocked provider; pins the env/secret wiring
  ```
