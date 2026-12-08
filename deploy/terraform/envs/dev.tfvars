# terraform apply -var-file=envs/dev.tfvars
environment = "dev"
aws_region  = "us-east-1"
owner       = "platform-team"

# Networking - single NAT to save cost
vpc_cidr           = "10.0.0.0/16"
az_count           = 2
single_nat_gateway = true

# EKS - small, SPOT capacity is fine for dev
eks_cluster_version     = "1.30"
eks_public_access_cidrs = ["0.0.0.0/0"] # restrict to office/VPN CIDRs
node_instance_types     = ["t3.large", "t3a.large"]
node_capacity_type      = "SPOT"
node_min_size           = 1
node_max_size           = 3
node_desired_size       = 2

# RDS - single AZ, no deletion protection
db_instance_class        = "db.t4g.small"
db_allocated_storage     = 20
db_max_allocated_storage = 50
db_multi_az              = false
db_backup_retention_days = 3
db_deletion_protection   = false

# Dev stack owns ECR repos + the account's GitHub OIDC provider
create_ecr_repositories     = true
create_github_oidc_provider = true
github_org                  = "your-github-org"
github_repo                 = "HealthAI-Platform"

secret_recovery_window_days = 0 # immediate delete in dev
log_retention_days          = 14
alarm_email                 = ""
