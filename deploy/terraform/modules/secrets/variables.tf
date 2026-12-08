variable "name_prefix" {
  description = "Secret name prefix, e.g. healthai/dev"
  type        = string
}

variable "recovery_window_in_days" {
  type    = number
  default = 7
}
