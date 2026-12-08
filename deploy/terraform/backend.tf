# Remote state: S3 + DynamoDB locking.
# 1) Create once (outside this stack), e.g.:
#      aws s3api create-bucket --bucket healthai-tfstate-<account-id> --region us-east-1
#      aws s3api put-bucket-versioning --bucket healthai-tfstate-<account-id> --versioning-configuration Status=Enabled
#      aws dynamodb create-table --table-name healthai-tf-locks \
#        --attribute-definitions AttributeName=LockID,AttributeType=S \
#        --key-schema AttributeName=LockID,KeyType=HASH --billing-mode PAY_PER_REQUEST
# 2) Uncomment below and run per environment:
#      terraform init -backend-config="key=healthai/dev/terraform.tfstate"
#
# terraform {
#   backend "s3" {
#     bucket         = "healthai-tfstate-<account-id>"
#     key            = "healthai/dev/terraform.tfstate" # override with -backend-config per env
#     region         = "us-east-1"
#     dynamodb_table = "healthai-tf-locks"
#     encrypt        = true
#   }
# }
