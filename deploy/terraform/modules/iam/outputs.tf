output "backend_ai_role_arn" {
  value = aws_iam_role.backend_ai.arn
}

output "backend_java_role_arn" {
  value = aws_iam_role.backend_java.arn
}

output "external_secrets_role_arn" {
  value = aws_iam_role.external_secrets.arn
}

output "github_actions_role_arn" {
  value = aws_iam_role.github_actions.arn
}
