output "job_name" {
  description = "Container Apps Job name (the release workflow updates this job's image)."
  value       = azurerm_container_app_job.watcher.name
}

output "job_id" {
  value = azurerm_container_app_job.watcher.id
}

output "resource_group_name" {
  value = data.azurerm_resource_group.existing.name
}

output "container_app_environment_id" {
  description = "The shared environment the job runs in (owned by the assistant repo)."
  value       = data.azurerm_container_app_environment.existing.id
}

output "schedule_cron_expression" {
  description = "When the job runs (five-field cron, UTC)."
  value       = var.schedule_cron_expression
}
