provider "aws" {
  region = var.aws_region

  # Applied to every taggable resource - useful for cost allocation & HIPAA asset inventory.
  default_tags {
    tags = {
      Project     = var.project
      Environment = var.environment
      ManagedBy   = "terraform"
      Owner       = var.owner
      DataClass   = "PHI"
    }
  }
}
