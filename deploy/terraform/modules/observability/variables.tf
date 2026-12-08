variable "name" {
  type = string
}

variable "aws_region" {
  type = string
}

variable "eks_cluster_name" {
  type = string
}

variable "rds_instance_id" {
  type = string
}

variable "rds_allocated_storage" {
  description = "Allocated storage in GiB (for the free-storage alarm threshold)."
  type        = number
}

variable "rds_cpu_threshold" {
  type    = number
  default = 80
}

variable "rds_max_connections_threshold" {
  type    = number
  default = 150
}

variable "alarm_email" {
  type    = string
  default = ""
}

variable "log_retention_days" {
  type    = number
  default = 30
}
