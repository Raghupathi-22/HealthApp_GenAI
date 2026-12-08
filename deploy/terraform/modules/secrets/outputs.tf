output "secret_arns" {
  value = [
    aws_secretsmanager_secret.jwt.arn,
    aws_secretsmanager_secret.internal_api_key.arn,
  ]
}

output "secret_names" {
  value = {
    jwt_secret       = aws_secretsmanager_secret.jwt.name
    internal_api_key = aws_secretsmanager_secret.internal_api_key.name
  }
}

output "kms_key_arn" {
  value = aws_kms_key.secrets.arn
}
