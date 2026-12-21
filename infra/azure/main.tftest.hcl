# Plan-only tests with a mocked azurerm provider: no Azure credentials, no state. They pin the
# wiring that `terraform validate` cannot see (dynamic env/secret blocks, trigger defaults).
# Run with `terraform test` after `terraform init -backend=false`.

mock_provider "azurerm" {
  mock_data "azurerm_resource_group" {
    defaults = {
      location = "westus2"
    }
  }

  mock_data "azurerm_container_app_environment" {
    defaults = {
      id = "/subscriptions/x/resourceGroups/rg-job-assist/providers/Microsoft.App/managedEnvironments/cae-ai-job-assist"
    }
  }
}

variables {
  subscription_id       = "x"
  datasource_url        = "jdbc:postgresql://ep-example.us-west-2.aws.neon.tech/watcher?sslmode=require"
  datasource_username   = "watcher"
  datasource_password   = "p"
  assistant_base_url    = "https://example.azurecontainerapps.io"
  assistant_hmac_secret = "s"
}

run "defaults" {
  command = plan

  assert {
    condition     = azurerm_container_app_job.watcher.schedule_trigger_config[0].cron_expression == "0 */3 * * *"
    error_message = "Default schedule must be every 3 hours."
  }

  assert {
    condition     = azurerm_container_app_job.watcher.schedule_trigger_config[0].parallelism == 1
    error_message = "Only one replica may run per execution."
  }

  assert {
    condition = contains(
      [for e in azurerm_container_app_job.watcher.template[0].container[0].env : "${e.name}=${coalesce(e.value, e.secret_name)}"],
      "WATCHER_TARGETS_SOURCE=assistant",
    )
    error_message = "The job must run in integrated mode (targets from the assistant)."
  }

  assert {
    condition = contains(
      [for e in azurerm_container_app_job.watcher.template[0].container[0].env : "${e.name}=${coalesce(e.value, e.secret_name)}"],
      "WATCHER_SINKS_EMAIL_ENABLED=false",
    )
    error_message = "The email digest must be explicitly off unless email_enabled is set."
  }
}

run "email_enabled" {
  command = plan

  variables {
    email_enabled = true
    email_to      = "a@b.c"
    smtp_username = "a@b.c"
    smtp_password = "p"
  }

  assert {
    condition = contains(
      [for e in azurerm_container_app_job.watcher.template[0].container[0].env : e.name],
      "SPRING_MAIL_PASSWORD",
    )
    error_message = "Enabling email must wire the SMTP password secret into the container."
  }
}
