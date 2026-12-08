variable "name" {
  type = string
}

variable "aws_region" {
  type = string
}

variable "namespace" {
  description = "Kubernetes namespace of the service accounts."
  type        = string
  default     = "healthai"
}

variable "oidc_provider_arn" {
  description = "EKS IRSA OIDC provider ARN."
  type        = string
}

variable "oidc_provider" {
  description = "EKS OIDC issuer without https://"
  type        = string
}

variable "eks_cluster_arn" {
  type = string
}

variable "s3_bucket_arn" {
  type = string
}

variable "s3_kms_key_arn" {
  type = string
}

variable "secret_arns" {
  type = list(string)
}

variable "secret_kms_key_arns" {
  type = list(string)
}

variable "bedrock_model_ids" {
  description = "Bedrock foundation model IDs backend-ai may invoke."
  type        = list(string)
}

variable "ecr_repository_arns" {
  type = list(string)
}

variable "github_org" {
  type = string
}

variable "github_repo" {
  type = string
}

variable "create_github_oidc_provider" {
  type    = bool
  default = true
}
