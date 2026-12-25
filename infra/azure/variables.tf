# Defaults point at the assistant repo's live resources: the watcher job shares that Container
# Apps environment (and its free monthly grant) instead of creating its own. Everything here is
# supplied by CI as TF_VAR_* (see .github/workflows/terraform.yml); secrets are GitHub secrets,
# never committed. See README.md in this directory for the one-time manual setup.

variable "subscription_id" {
  description = "Azure subscription ID. Supplied by CI as TF_VAR_subscription_id."
  type        = string
}

variable "location" {
  description = "Azure region of the existing resource group and Container Apps environment."
  type        = string
  default     = "westus2"
}

variable "resource_group_name" {
  description = "Existing resource group (owned by the assistant repo's Terraform; only read here)."
  type        = string
  default     = "rg-job-assist"
}

variable "container_app_environment_name" {
  description = "Existing Container Apps environment (owned by the assistant repo's Terraform; only read here)."
  type        = string
  default     = "cae-ai-job-assist"
}

variable "job_name" {
  description = "Name of the Container Apps Job that runs the watcher."
  type        = string
  default     = "job-posting-watcher"
}

variable "image" {
  description = <<-EOT
    Image used only when Terraform creates the job. After that the release workflow owns the
    running image (Terraform ignores it), so this never rolls back a deployment. The GHCR
    package must be public: the job has no registry credentials.
  EOT
  type        = string
  default     = "ghcr.io/salmanfs815/job-posting-watcher:latest"
}

variable "schedule_cron_expression" {
  description = "Five-field cron (UTC) for the job's schedule trigger. Default: every 3 hours."
  type        = string
  default     = "0 */3 * * *"
}

variable "replica_timeout_in_seconds" {
  description = "Hard limit for one run. A run that hits it is killed; the next scheduled run retries the work."
  type        = number
  default     = 1800

  validation {
    condition     = var.replica_timeout_in_seconds >= 60 && var.replica_timeout_in_seconds <= 86400
    error_message = "replica_timeout_in_seconds must be between 60 and 86400."
  }
}

variable "replica_retry_limit" {
  description = "Retries of a failed replica within one execution. Runs are idempotent (advisory lock + outbox), so one retry is safe."
  type        = number
  default     = 1

  validation {
    condition     = var.replica_retry_limit >= 0 && var.replica_retry_limit <= 10
    error_message = "replica_retry_limit must be between 0 and 10."
  }
}

variable "cpu" {
  description = "vCPU per replica. Consumption billing is per second; a few minutes every 3 hours stays inside the free grant."
  type        = number
  default     = 0.5
}

variable "memory" {
  description = "Memory per replica (Container Apps format, e.g. \"1Gi\", spelled the way Azure returns it or every plan shows a change). The JVM caps its heap at 75% of this."
  type        = string
  default     = "1Gi"
}

# --- Database (Neon free tier, created by hand; see README.md) -------------------------------

variable "datasource_url" {
  description = <<-EOT
    JDBC URL of the Neon database, e.g.
    jdbc:postgresql://ep-xxx.us-west-2.aws.neon.tech/watcher?sslmode=require
    Use the direct (non-pooled) endpoint: the run lock is a session-level advisory lock, which
    transaction pooling breaks. Stored as a Container Apps secret.
  EOT
  type        = string
  sensitive   = true

  validation {
    condition     = startswith(var.datasource_url, "jdbc:postgresql://")
    error_message = "datasource_url must be a JDBC PostgreSQL URL (jdbc:postgresql://...), not Neon's postgresql:// connection string."
  }
}

variable "datasource_username" {
  description = "Neon database user (the user part of the Neon connection string)."
  type        = string
}

variable "datasource_password" {
  description = "Neon database password. Stored as a Container Apps secret."
  type        = string
  sensitive   = true
}

# --- Assistant (integrated mode) --------------------------------------------------------------

variable "assistant_base_url" {
  description = "Public base URL of the assistant API, e.g. https://ai-job-assist-backend.<suffix>.westus2.azurecontainerapps.io (no trailing slash)."
  type        = string

  validation {
    condition     = startswith(var.assistant_base_url, "https://") && !endswith(var.assistant_base_url, "/")
    error_message = "assistant_base_url must be an https:// URL with no trailing slash."
  }
}

variable "assistant_hmac_secret" {
  description = <<-EOT
    Shared HMAC secret for the assistant's /internal/* endpoints. Must equal the value the
    assistant repo generated (its watcher-hmac-secret Container Apps secret). Stored as a
    Container Apps secret; see README.md for how to copy it across without committing it.
  EOT
  type        = string
  sensitive   = true
}

# --- Email digest (optional; off unless email_enabled) ----------------------------------------

variable "email_enabled" {
  description = "Also send the email digest from the scheduled job. Requires the smtp_* and email_* variables below."
  type        = bool
  default     = false
}

variable "email_to" {
  description = "Digest recipient. Required when email_enabled is true."
  type        = string
  default     = ""
}

variable "email_from" {
  description = "Digest sender. With Gmail this must be the authenticated account (or a verified alias)."
  type        = string
  default     = "job-posting-watcher@localhost"
}

variable "smtp_host" {
  description = "SMTP host, e.g. smtp.gmail.com."
  type        = string
  default     = "smtp.gmail.com"
}

variable "smtp_port" {
  description = "SMTP port (587 for STARTTLS submission)."
  type        = number
  default     = 587
}

variable "smtp_username" {
  description = "SMTP username, e.g. the Gmail address."
  type        = string
  default     = ""
}

variable "smtp_password" {
  description = "SMTP password (a Gmail app password). Stored as a Container Apps secret."
  type        = string
  sensitive   = true
  default     = ""
}

variable "smtp_auth" {
  description = "Whether SMTP requires authentication (WATCHER_SMTP_AUTH)."
  type        = bool
  default     = true
}

variable "smtp_starttls" {
  description = "Whether to require STARTTLS (WATCHER_SMTP_STARTTLS)."
  type        = bool
  default     = true
}

# --- Observability (optional) -----------------------------------------------------------------

variable "otel_exporter_otlp_endpoint" {
  description = "OTLP/HTTP endpoint for traces and metrics (OTEL_EXPORTER_OTLP_ENDPOINT). Empty = no exporter configured. Nothing free is wired up in Azure by default; local Grafana is in docker-compose.yml."
  type        = string
  default     = ""
}
