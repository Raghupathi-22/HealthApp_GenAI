# Observability: CloudWatch log groups, RDS alarms -> SNS, and a platform dashboard.
#
# Container Insights note: EKS metrics/logs (ContainerInsights namespace) are collected by the
# `amazon-cloudwatch-observability` EKS addon, enabled in modules/eks via
# var.enable_container_insights. Fluent Bit from that addon ships pod logs to
# /aws/containerinsights/<cluster>/application, which the dashboard below queries.

resource "aws_cloudwatch_log_group" "application" {
  name              = "/healthai/${var.name}/application"
  retention_in_days = var.log_retention_days
}

resource "aws_cloudwatch_log_group" "audit" {
  name              = "/healthai/${var.name}/audit"
  retention_in_days = max(var.log_retention_days, 365) # PHI access audit trail
}

resource "aws_sns_topic" "alarms" {
  name              = "${var.name}-alarms"
  kms_master_key_id = "alias/aws/sns"
}

resource "aws_sns_topic_subscription" "email" {
  count     = var.alarm_email == "" ? 0 : 1
  topic_arn = aws_sns_topic.alarms.arn
  protocol  = "email"
  endpoint  = var.alarm_email
}

# ---- RDS alarms ----
resource "aws_cloudwatch_metric_alarm" "rds_cpu" {
  alarm_name          = "${var.name}-rds-cpu-high"
  alarm_description   = "RDS CPU > ${var.rds_cpu_threshold}% for 15 minutes"
  namespace           = "AWS/RDS"
  metric_name         = "CPUUtilization"
  statistic           = "Average"
  period              = 300
  evaluation_periods  = 3
  threshold           = var.rds_cpu_threshold
  comparison_operator = "GreaterThanThreshold"
  treat_missing_data  = "notBreaching"
  dimensions          = {
    DBInstanceIdentifier = var.rds_instance_id
  }
  alarm_actions = [aws_sns_topic.alarms.arn]
  ok_actions    = [aws_sns_topic.alarms.arn]
}

resource "aws_cloudwatch_metric_alarm" "rds_free_storage" {
  alarm_name          = "${var.name}-rds-free-storage-low"
  alarm_description   = "RDS free storage below 20% of allocated"
  namespace           = "AWS/RDS"
  metric_name         = "FreeStorageSpace"
  statistic           = "Minimum"
  period              = 300
  evaluation_periods  = 2
  threshold           = var.rds_allocated_storage * 1024 * 1024 * 1024 * 0.2
  comparison_operator = "LessThanThreshold"
  treat_missing_data  = "breaching"
  dimensions          = {
    DBInstanceIdentifier = var.rds_instance_id
  }
  alarm_actions = [aws_sns_topic.alarms.arn]
  ok_actions    = [aws_sns_topic.alarms.arn]
}

resource "aws_cloudwatch_metric_alarm" "rds_freeable_memory" {
  alarm_name          = "${var.name}-rds-freeable-memory-low"
  alarm_description   = "RDS freeable memory below 256 MiB"
  namespace           = "AWS/RDS"
  metric_name         = "FreeableMemory"
  statistic           = "Average"
  period              = 300
  evaluation_periods  = 3
  threshold           = 268435456
  comparison_operator = "LessThanThreshold"
  dimensions          = {
    DBInstanceIdentifier = var.rds_instance_id
  }
  alarm_actions = [aws_sns_topic.alarms.arn]
}

resource "aws_cloudwatch_metric_alarm" "rds_connections" {
  alarm_name          = "${var.name}-rds-connections-high"
  alarm_description   = "RDS connections unusually high (connection pool leak?)"
  namespace           = "AWS/RDS"
  metric_name         = "DatabaseConnections"
  statistic           = "Maximum"
  period              = 300
  evaluation_periods  = 2
  threshold           = var.rds_max_connections_threshold
  comparison_operator = "GreaterThanThreshold"
  dimensions          = {
    DBInstanceIdentifier = var.rds_instance_id
  }
  alarm_actions = [aws_sns_topic.alarms.arn]
}

# ---- Dashboard ----
resource "aws_cloudwatch_dashboard" "platform" {
  dashboard_name = "${var.name}-platform"

  dashboard_body = jsonencode({
    widgets = [
      {
        type       = "metric"
        x          = 0
        y          = 0
        width      = 12
        height     = 6
        properties = {
          title   = "RDS CPU / Connections"
          region  = var.aws_region
          stat    = "Average"
          period  = 300
          metrics = [
            ["AWS/RDS", "CPUUtilization", "DBInstanceIdentifier", var.rds_instance_id],
            [".", "DatabaseConnections", ".", ".", { yAxis = "right" }],
          ]
        }
      },
      {
        type       = "metric"
        x          = 12
        y          = 0
        width      = 12
        height     = 6
        properties = {
          title   = "RDS Free Storage / Memory (bytes)"
          region  = var.aws_region
          stat    = "Minimum"
          period  = 300
          metrics = [
            ["AWS/RDS", "FreeStorageSpace", "DBInstanceIdentifier", var.rds_instance_id],
            [".", "FreeableMemory", ".", "."],
          ]
        }
      },
      {
        type       = "metric"
        x          = 0
        y          = 6
        width      = 12
        height     = 6
        properties = {
          title   = "EKS Node CPU / Memory % (Container Insights)"
          region  = var.aws_region
          stat    = "Average"
          period  = 300
          metrics = [
            ["ContainerInsights", "node_cpu_utilization", "ClusterName", var.eks_cluster_name],
            [".", "node_memory_utilization", ".", "."],
          ]
        }
      },
      {
        type       = "metric"
        x          = 12
        y          = 6
        width      = 12
        height     = 6
        properties = {
          title   = "Pod restarts / running pods"
          region  = var.aws_region
          stat    = "Sum"
          period  = 300
          metrics = [
            ["ContainerInsights", "pod_number_of_container_restarts", "ClusterName", var.eks_cluster_name, "Namespace", "healthai"],
            [".", "namespace_number_of_running_pods", "ClusterName", var.eks_cluster_name, "Namespace", "healthai", { stat = "Average" }],
          ]
        }
      },
      {
        type       = "log"
        x          = 0
        y          = 12
        width      = 24
        height     = 6
        properties = {
          title  = "Application errors (last 1h)"
          region = var.aws_region
          query  = "SOURCE '/aws/containerinsights/${var.eks_cluster_name}/application' | fields @timestamp, kubernetes.container_name, log | filter log like /ERROR/ | sort @timestamp desc | limit 50"
          view   = "table"
        }
      },
    ]
  })
}
