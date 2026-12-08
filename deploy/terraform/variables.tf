# ---------------------------------------------------------------------------
# General
# ---------------------------------------------------------------------------
variable "project" {
  description = "Project name, used as a prefix for all resources."
  type        = string
  default     = "healthai"
}

variable "environment" {
  description = "Deployment environment (dev | staging | prod)."
  type        = string

  validation {
    condition     = contains(["dev", "staging", "prod"], var.environment)
    error_message = "environment must be one of dev, staging, prod."
  }
}

variable "aws_region" {
  description = "AWS region. Must offer Bedrock with Claude 3 Sonnet + Titan Embeddings v2."
  type        = string
  default     = "us-east-1"
}

variable "owner" {
  description = "Owning team (tag)."
  type        = string
  default     = "platform-team"
}

# ---------------------------------------------------------------------------
# Networking
# ---------------------------------------------------------------------------
variable "vpc_cidr" {
  description = "VPC CIDR. Keep in sync with the ipBlock in deploy/k8s/base/networkpolicies.yaml."
  type        = string
  default     = "10.0.0.0/16"
}

variable "az_count" {
  description = "Number of availability zones to span."
  type        = number
  default     = 3
}

variable "single_nat_gateway" {
  description = "Use one shared NAT gateway (cheaper, dev) instead of one per AZ (HA, prod)."
  type        = bool
  default     = true
}

# ---------------------------------------------------------------------------
# EKS
# ---------------------------------------------------------------------------
variable "eks_cluster_version" {
  description = "Kubernetes version for EKS."
  type        = string
  default     = "1.30"
}

variable "eks_public_access_cidrs" {
  description = "CIDRs allowed to reach the public EKS API endpoint."
  type        = list(string)
  default     = ["0.0.0.0/0"]
}

variable "node_instance_types" {
  description = "Instance types for the managed node group."
  type        = list(string)
  default     = ["t3.large"]
}

variable "node_capacity_type" {
  description = "ON_DEMAND or SPOT."
  type        = string
  default     = "ON_DEMAND"
}

variable "node_min_size" {
  type    = number
  default = 2
}

variable "node_max_size" {
  type    = number
  default = 4
}

variable "node_desired_size" {
  type    = number
  default = 2
}

variable "enable_container_insights" {
  description = "Install the amazon-cloudwatch-observability EKS addon (Container Insights)."
  type        = bool
  default     = true
}

# ---------------------------------------------------------------------------
# RDS
# ---------------------------------------------------------------------------
variable "db_instance_class" {
  type    = string
  default = "db.t4g.medium"
}

variable "db_allocated_storage" {
  description = "Initial storage (GiB)."
  type        = number
  default     = 20
}

variable "db_max_allocated_storage" {
  description = "Storage autoscaling ceiling (GiB)."
  type        = number
  default     = 100
}

variable "db_multi_az" {
  type    = bool
  default = false
}

variable "db_backup_retention_days" {
  type    = number
  default = 7
}

variable "db_deletion_protection" {
  type    = bool
  default = false
}

# ---------------------------------------------------------------------------
# App / AI
# ---------------------------------------------------------------------------
variable "k8s_namespace" {
  description = "Namespace where the app runs (matches deploy/k8s)."
  type        = string
  default     = "healthai"
}

variable "bedrock_chat_model_id" {
  type    = string
  default = "anthropic.claude-3-sonnet-20240229-v1:0"
}

variable "bedrock_embed_model_id" {
  type    = string
  default = "amazon.titan-embed-text-v2:0"
}

variable "create_ecr_repositories" {
  description = "Create ECR repositories. Set false when another env stack in the same account already owns them."
  type        = bool
  default     = true
}

variable "s3_noncurrent_version_expiration_days" {
  type    = number
  default = 90
}

variable "secret_recovery_window_days" {
  type    = number
  default = 7
}

# ---------------------------------------------------------------------------
# CI/CD + Observability
# ---------------------------------------------------------------------------
variable "github_org" {
  description = "GitHub org/user that owns the repository (for OIDC trust)."
  type        = string
}

variable "github_repo" {
  description = "GitHub repository name (for OIDC trust)."
  type        = string
  default     = "HealthAI-Platform"
}

variable "create_github_oidc_provider" {
  description = "Create the GitHub OIDC provider (only one per AWS account - set false in the second env)."
  type        = bool
  default     = true
}

variable "alarm_email" {
  description = "Email subscribed to the alarms SNS topic (empty = no subscription)."
  type        = string
  default     = ""
}

variable "log_retention_days" {
  type    = number
  default = 30
}
