variable "bucket_name" {
  type = string
}

variable "force_destroy" {
  description = "Allow destroying a non-empty bucket (never in prod)."
  type        = bool
  default     = false
}

variable "noncurrent_version_expiration_days" {
  type    = number
  default = 90
}
