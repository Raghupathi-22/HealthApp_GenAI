# ARNs/URLs are derived from names so they are valid whether or not this stack created the repos.
output "repository_urls" {
  value = { for k, name in local.repo_names : k => "${local.registry}/${name}" }
}

output "repository_arns" {
  value = [for name in values(local.repo_names) : "arn:aws:ecr:${data.aws_region.current.name}:${data.aws_caller_identity.current.account_id}:repository/${name}"]
}

output "registry" {
  value = local.registry
}
