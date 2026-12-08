variable "create" {
  description = "Create the repositories (false = they already exist in this account)."
  type        = bool
  default     = true
}

variable "project" {
  type = string
}

variable "repositories" {
  type    = list(string)
  default = ["frontend", "backend-java", "backend-ai"]
}

variable "max_image_count" {
  type    = number
  default = 50
}

variable "force_delete" {
  type    = bool
  default = false
}
