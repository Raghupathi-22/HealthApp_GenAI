# terraform apply -var-file=envs/prod.tfvars
environment = "prod"
aws_region  = "us-east-1"
owner       = "platform-team"

# Networking - NAT gateway per AZ for HA
vpc_cidr           = "10.0.0.0/16" # separate account assumed; use e.g. 10.1.0.0/16 if peering with dev
az_count           = 3
single_nat_gateway = false

# EKS
eks_cluster_version     = "1.30"
eks_public_access_cidrs = ["203.0.113.0/24"] # CHANGE: corporate VPN / CI egress CIDRs
node_instance_types     = ["m6i.xlarge"]
node_capacity_type      = "ON_DEMAND"
node_min_size           = 3
node_max_size           = 9
node_desired_size       = 3

# RDS - Multi-AZ, protected, longer backups
db_instance_class        = "db.r6g.large"
db_allocated_storage     = 100
db_max_allocated_storage = 500
db_multi_az              = true
db_backup_retention_days = 30
db_deletion_protection   = true

# If prod lives in the same AWS account as dev, set both of these to false
# (ECR repos and the GitHub OIDC provider are account-wide singletons).
create_ecr_repositories     = true
create_github_oidc_provider = true
github_org                  = "your-github-org"
github_repo                 = "HealthAI-Platform"

secret_recovery_window_days = 30
log_retention_days          = 90
alarm_email                 = "oncall@healthai.example.com"
