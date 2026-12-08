output "aws_region" {
  value = var.aws_region
}

output "account_id" {
  value = local.account_id
}

output "vpc_id" {
  value = module.vpc.vpc_id
}

output "eks_cluster_name" {
  value = module.eks.cluster_name
}

output "eks_cluster_endpoint" {
  value = module.eks.cluster_endpoint
}

output "configure_kubectl" {
  description = "Command to configure kubectl for this cluster."
  value       = "aws eks update-kubeconfig --region ${var.aws_region} --name ${module.eks.cluster_name}"
}

output "rds_endpoint" {
  description = "RDS hostname - use in DB_URL: jdbc:postgresql://<endpoint>:5432/healthai"
  value       = module.rds.address
}

output "rds_master_secret_arn" {
  description = "Secrets Manager ARN holding the RDS master credentials (JSON username/password)."
  value       = module.rds.master_user_secret_arn
}

output "reports_bucket_name" {
  value = module.s3.bucket_name
}

output "ecr_repository_urls" {
  value = module.ecr.repository_urls
}

output "ecr_registry" {
  value = "${local.account_id}.dkr.ecr.${var.aws_region}.amazonaws.com"
}

output "secret_names" {
  value = module.secrets.secret_names
}

output "irsa_backend_ai_role_arn" {
  value = module.iam.backend_ai_role_arn
}

output "irsa_backend_java_role_arn" {
  value = module.iam.backend_java_role_arn
}

output "irsa_external_secrets_role_arn" {
  value = module.iam.external_secrets_role_arn
}

output "irsa_load_balancer_controller_role_arn" {
  value = module.eks.lb_controller_role_arn
}

output "github_actions_role_arn" {
  description = "Set as the AWS_ROLE_ARN secret/variable in GitHub Actions."
  value       = module.iam.github_actions_role_arn
}

output "alarms_sns_topic_arn" {
  value = module.observability.sns_topic_arn
}

output "cloudwatch_dashboard_name" {
  value = module.observability.dashboard_name
}
