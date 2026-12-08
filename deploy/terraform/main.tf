# HealthAI Platform - AWS infrastructure
#
#   VPC (public / private / database subnets, NAT)
#    +-- EKS (managed node group, IRSA, addons)  <- frontend, backend-java, backend-ai
#    +-- RDS PostgreSQL 16 (private, KMS, Secrets Manager-managed master password)
#   S3 (reports + FAISS snapshots), ECR (3 repos), Secrets Manager (JWT, internal API key)
#   IAM (IRSA roles, GitHub OIDC CI role), CloudWatch (logs, alarms, dashboard, SNS)
#
# Usage:
#   terraform init
#   terraform plan  -var-file=envs/dev.tfvars
#   terraform apply -var-file=envs/dev.tfvars

data "aws_caller_identity" "current" {}
data "aws_availability_zones" "available" {
  state = "available"
}

locals {
  name       = "${var.project}-${var.environment}"
  account_id = data.aws_caller_identity.current.account_id
  azs        = slice(data.aws_availability_zones.available.names, 0, var.az_count)
}

module "vpc" {
  source = "./modules/vpc"

  name               = local.name
  cidr               = var.vpc_cidr
  azs                = local.azs
  single_nat_gateway = var.single_nat_gateway
  cluster_name       = local.name
}

module "eks" {
  source = "./modules/eks"

  cluster_name              = local.name
  cluster_version           = var.eks_cluster_version
  vpc_id                    = module.vpc.vpc_id
  private_subnet_ids        = module.vpc.private_subnet_ids
  public_access_cidrs       = var.eks_public_access_cidrs
  node_instance_types       = var.node_instance_types
  node_capacity_type        = var.node_capacity_type
  node_min_size             = var.node_min_size
  node_max_size             = var.node_max_size
  node_desired_size         = var.node_desired_size
  enable_container_insights = var.enable_container_insights
  log_retention_days        = var.log_retention_days
}

module "rds" {
  source = "./modules/rds"

  name                       = local.name
  vpc_id                     = module.vpc.vpc_id
  db_subnet_group_name       = module.vpc.database_subnet_group_name
  allowed_security_group_ids = [module.eks.node_security_group_id]
  instance_class             = var.db_instance_class
  allocated_storage          = var.db_allocated_storage
  max_allocated_storage      = var.db_max_allocated_storage
  multi_az                   = var.db_multi_az
  backup_retention_days      = var.db_backup_retention_days
  deletion_protection        = var.db_deletion_protection
}

module "s3" {
  source = "./modules/s3"

  bucket_name                        = "${local.name}-reports-${local.account_id}"
  noncurrent_version_expiration_days = var.s3_noncurrent_version_expiration_days
}

module "ecr" {
  source = "./modules/ecr"

  create       = var.create_ecr_repositories
  project      = var.project
  repositories = ["frontend", "backend-java", "backend-ai"]
}

module "secrets" {
  source = "./modules/secrets"

  name_prefix             = "${var.project}/${var.environment}"
  recovery_window_in_days = var.secret_recovery_window_days
}

module "iam" {
  source = "./modules/iam"

  name                        = local.name
  aws_region                  = var.aws_region
  namespace                   = var.k8s_namespace
  oidc_provider_arn           = module.eks.oidc_provider_arn
  oidc_provider               = module.eks.oidc_provider
  eks_cluster_arn             = module.eks.cluster_arn
  s3_bucket_arn               = module.s3.bucket_arn
  s3_kms_key_arn              = module.s3.kms_key_arn
  secret_arns                 = concat(module.secrets.secret_arns, [module.rds.master_user_secret_arn])
  secret_kms_key_arns         = [module.secrets.kms_key_arn, module.rds.kms_key_arn]
  bedrock_model_ids           = [var.bedrock_chat_model_id, var.bedrock_embed_model_id]
  ecr_repository_arns         = module.ecr.repository_arns
  github_org                  = var.github_org
  github_repo                 = var.github_repo
  create_github_oidc_provider = var.create_github_oidc_provider
}

# Grant the GitHub Actions deploy role access to the cluster (EKS access entries API).
# Cluster-admin is required because the kustomize bundle includes cluster-scoped objects
# (Namespace, StorageClass); tighten to namespace-scoped AmazonEKSEditPolicy if those are pre-created.
resource "aws_eks_access_entry" "github_actions" {
  cluster_name  = module.eks.cluster_name
  principal_arn = module.iam.github_actions_role_arn
  type          = "STANDARD"
}

resource "aws_eks_access_policy_association" "github_actions" {
  cluster_name  = module.eks.cluster_name
  principal_arn = module.iam.github_actions_role_arn
  policy_arn    = "arn:aws:eks::aws:cluster-access-policy/AmazonEKSClusterAdminPolicy"

  access_scope {
    type = "cluster"
  }

  depends_on = [aws_eks_access_entry.github_actions]
}

module "observability" {
  source = "./modules/observability"

  name                  = local.name
  aws_region            = var.aws_region
  eks_cluster_name      = module.eks.cluster_name
  rds_instance_id       = module.rds.instance_id
  rds_allocated_storage = var.db_allocated_storage
  alarm_email           = var.alarm_email
  log_retention_days    = var.log_retention_days
}
