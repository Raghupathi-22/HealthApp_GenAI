# Application secrets in AWS Secrets Manager (synced into k8s by External Secrets Operator).
#   <prefix>/jwt-secret        base64, 384-bit HS256 signing key (shared by Java + Python)
#   <prefix>/internal-api-key  Java -> Python service-to-service key
resource "aws_kms_key" "secrets" {
  description             = "${var.name_prefix} application secrets key"
  deletion_window_in_days = 30
  enable_key_rotation     = true
}

resource "aws_kms_alias" "secrets" {
  name          = "alias/${replace(var.name_prefix, "/", "-")}-secrets"
  target_key_id = aws_kms_key.secrets.key_id
}

resource "random_bytes" "jwt" {
  length = 48
}

resource "random_password" "internal_api_key" {
  length  = 48
  special = false
}

resource "aws_secretsmanager_secret" "jwt" {
  name                    = "${var.name_prefix}/jwt-secret"
  description             = "HS256 JWT signing key (base64)"
  kms_key_id              = aws_kms_key.secrets.arn
  recovery_window_in_days = var.recovery_window_in_days
}

resource "aws_secretsmanager_secret_version" "jwt" {
  secret_id     = aws_secretsmanager_secret.jwt.id
  secret_string = random_bytes.jwt.base64
}

resource "aws_secretsmanager_secret" "internal_api_key" {
  name                    = "${var.name_prefix}/internal-api-key"
  description             = "Shared key for backend-java -> backend-ai calls (X-Internal-Api-Key)"
  kms_key_id              = aws_kms_key.secrets.arn
  recovery_window_in_days = var.recovery_window_in_days
}

resource "aws_secretsmanager_secret_version" "internal_api_key" {
  secret_id     = aws_secretsmanager_secret.internal_api_key.id
  secret_string = random_password.internal_api_key.result
}
