# The watcher as a scheduled Azure Container Apps Job, in the assistant repo's existing
# environment. This configuration owns exactly one resource (the job); the resource group and
# environment are read through data sources and stay owned by the assistant repo's Terraform,
# so the two states never fight over shared resources.
#
# Cost: the environment is Consumption-only, so the job bills per second while a replica runs
# (a few minutes every 3 hours) against the subscription's free monthly grant, shared with the
# assistant backend. The database is Neon free tier, created by hand (see README.md) - there is
# deliberately no Neon provider here, official or otherwise.

data "azurerm_resource_group" "existing" {
  name = var.resource_group_name
}

data "azurerm_container_app_environment" "existing" {
  name                = var.container_app_environment_name
  resource_group_name = data.azurerm_resource_group.existing.name
}

locals {
  # Environment variables, named exactly as the app reads them (application.yml / .env.example,
  # Spring relaxed binding). Each entry sets either `value` or `secret_name`.
  base_env = [
    # One run per execution, then exit; the schedule trigger is the clock, not the app.
    { name = "WATCHER_MODE", value = "once" },
    # Integrated mode: targets come from the assistant, results are pushed back to it.
    { name = "WATCHER_TARGETS_SOURCE", value = "assistant" },
    { name = "WATCHER_SINKS_ASSISTANT_ENABLED", value = "true" },
    { name = "WATCHER_ASSISTANT_BASE_URL", value = var.assistant_base_url },
    { name = "WATCHER_ASSISTANT_HMAC_SECRET", secret_name = "assistant-hmac-secret" },
    # Database (Neon). The URL is a secret too: it names the endpoint and database.
    { name = "SPRING_DATASOURCE_URL", secret_name = "database-url" },
    { name = "SPRING_DATASOURCE_USERNAME", value = var.datasource_username },
    { name = "SPRING_DATASOURCE_PASSWORD", secret_name = "database-password" },
  ]

  email_env = var.email_enabled ? [
    { name = "WATCHER_SINKS_EMAIL_ENABLED", value = "true" },
    { name = "WATCHER_SINKS_EMAIL_TO", value = var.email_to },
    { name = "WATCHER_SINKS_EMAIL_FROM", value = var.email_from },
    { name = "SPRING_MAIL_HOST", value = var.smtp_host },
    { name = "SPRING_MAIL_PORT", value = tostring(var.smtp_port) },
    { name = "SPRING_MAIL_USERNAME", value = var.smtp_username },
    { name = "SPRING_MAIL_PASSWORD", secret_name = "smtp-password" },
    { name = "WATCHER_SMTP_AUTH", value = tostring(var.smtp_auth) },
    { name = "WATCHER_SMTP_STARTTLS", value = tostring(var.smtp_starttls) },
    ] : [
    # Explicit, so a watchlist file can never switch the digest on in integrated mode.
    { name = "WATCHER_SINKS_EMAIL_ENABLED", value = "false" },
  ]

  otel_env = var.otel_exporter_otlp_endpoint != "" ? [
    { name = "OTEL_EXPORTER_OTLP_ENDPOINT", value = var.otel_exporter_otlp_endpoint },
  ] : []

  env = concat(local.base_env, local.email_env, local.otel_env)

  secrets = merge(
    {
      "database-url"          = var.datasource_url
      "database-password"     = var.datasource_password
      "assistant-hmac-secret" = var.assistant_hmac_secret
    },
    var.email_enabled ? { "smtp-password" = var.smtp_password } : {},
  )
}

resource "azurerm_container_app_job" "watcher" {
  name                         = var.job_name
  resource_group_name          = data.azurerm_resource_group.existing.name
  location                     = var.location
  container_app_environment_id = data.azurerm_container_app_environment.existing.id
  workload_profile_name        = "Consumption"

  replica_timeout_in_seconds = var.replica_timeout_in_seconds
  replica_retry_limit        = var.replica_retry_limit

  schedule_trigger_config {
    cron_expression = var.schedule_cron_expression
    # One replica per execution, and it must succeed once. Overlapping executions are also
    # stopped in the app by the PostgreSQL advisory lock, but there is no reason to start two.
    parallelism              = 1
    replica_completion_count = 1
  }

  dynamic "secret" {
    for_each = nonsensitive(toset(keys(local.secrets)))
    content {
      name  = secret.value
      value = local.secrets[secret.value]
    }
  }

  template {
    container {
      name   = "watcher"
      image  = var.image
      cpu    = var.cpu
      memory = var.memory

      dynamic "env" {
        for_each = local.env
        content {
          name        = env.value.name
          value       = try(env.value.value, null)
          secret_name = try(env.value.secret_name, null)
        }
      }
    }
  }

  lifecycle {
    # Deleting the job would silently stop all watching; make that a deliberate, manual act
    # (remove this block first), never a side effect of a plan.
    prevent_destroy = true

    # The release workflow rolls out new images (az containerapp job update); Terraform owns
    # everything else and must never roll a deployment back to var.image.
    ignore_changes = [template[0].container[0].image]

    precondition {
      condition     = data.azurerm_resource_group.existing.location == var.location
      error_message = "Resource group ${var.resource_group_name} is in ${data.azurerm_resource_group.existing.location}, not ${var.location}. Fix var.location."
    }

    precondition {
      condition     = !var.email_enabled || (var.email_to != "" && var.smtp_host != "" && var.smtp_username != "" && var.smtp_password != "")
      error_message = "email_enabled requires email_to, smtp_host, smtp_username and smtp_password."
    }
  }
}
