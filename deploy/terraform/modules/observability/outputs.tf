output "sns_topic_arn" {
  value = aws_sns_topic.alarms.arn
}

output "dashboard_name" {
  value = aws_cloudwatch_dashboard.platform.dashboard_name
}

output "application_log_group" {
  value = aws_cloudwatch_log_group.application.name
}
