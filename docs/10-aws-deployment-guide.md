# 10 — AWS Deployment Guide (HealthAI Platform)

> **Scope.** How the HealthAI Platform is deployed to AWS using what is actually in this repository:
> `deploy/terraform` (root module + 8 modules + `envs/*.tfvars`), `deploy/k8s` (kustomize base, `dev`/`prod`
> overlays and the `external-secrets` component), `scripts/deploy-aws.sh`, `scripts/render-k8s.sh`,
> `scripts/smoke-test.sh`, the `Makefile`, and the GitHub Actions workflows (`ci.yml`, `cd.yml`,
> `deploy-env.yml`, `codeql.yml`, `dependabot.yml`).
>
> Where the code has a gap or an inconsistency, it is called out in a **⚠ Note** box rather than hidden.
> Prices are **approximate us-east-1 on-demand list prices** for orientation only — always confirm with the
> [AWS Pricing Calculator](https://calculator.aws/).

---

## Table of contents

1. [Architecture](#1-architecture)
2. [Repository map for deployment](#2-repository-map-for-deployment)
3. [Terraform: root module](#3-terraform-root-module)
4. [Terraform modules — every resource explained](#4-terraform-modules--every-resource-explained)
5. [Environment variables files (`envs/*.tfvars`)](#5-environment-variables-files-envstfvars)
6. [Step-by-step deployment](#6-step-by-step-deployment)
7. [Kubernetes manifests — every file explained](#7-kubernetes-manifests--every-file-explained)
8. [CI/CD pipeline](#8-cicd-pipeline)
9. [Observability](#9-observability)
10. [Security](#10-security)
11. [Cost estimates and optimization](#11-cost-estimates-and-optimization)
12. [Disaster recovery and backup](#12-disaster-recovery-and-backup)
13. [Teardown](#13-teardown)
14. [Troubleshooting](#14-troubleshooting)
15. [Known gaps found while documenting](#15-known-gaps-found-while-documenting)
16. [Study notes](#16-study-notes)
17. [Interview Q&A](#17-interview-qa)
18. [Exercises](#18-exercises)

---

## 1. Architecture

```mermaid
flowchart TB
    user(["Patient browser"]) -->|"HTTPS 443 (TLS 1.3/1.2 policy)"| alb

    subgraph aws["AWS account / region (default us-east-1)"]
        direction TB
        subgraph vpc["VPC 10.0.0.0/16 (modules/vpc) — 2 AZs dev, 3 AZs prod"]
            direction TB
            subgraph pub["Public subnets /24 (kubernetes.io/role/elb)"]
                alb["Application Load Balancer<br/>(AWS LB Controller, Ingress 'healthai')"]
                nat["NAT Gateway(s)<br/>single (dev) / per-AZ (prod)"]
            end
            subgraph priv["Private subnets /20 (EKS nodes + pod IPs)"]
                subgraph eks["EKS 1.30 cluster (modules/eks) — namespace healthai"]
                    fe["frontend<br/>nginx :8080 (svc :80)"]
                    java["backend-java<br/>Spring Boot :8080"]
                    ai["backend-ai<br/>FastAPI :8000"]
                    pvc[("PVC faiss-index<br/>EBS gp3 (RWO)")]
                    eso["External Secrets<br/>Operator"]
                    lbc["AWS Load Balancer<br/>Controller"]
                    cwa["CloudWatch agent +<br/>Fluent Bit (addon)"]
                end
            end
            subgraph dbsn["Database subnets /24 (isolated)"]
                rds[("RDS PostgreSQL 16<br/>KMS, force_ssl, Multi-AZ (prod)")]
            end
            s3ep["S3 Gateway VPC endpoint"]
        end

        s3[("S3 reports bucket<br/>SSE-KMS, versioned, TLS-only")]
        ecr[("ECR: healthai/frontend,<br/>backend-java, backend-ai")]
        sm["Secrets Manager<br/>jwt-secret, internal-api-key,<br/>RDS master secret"]
        kms["KMS CMKs<br/>(rds, s3, secrets)"]
        bedrock["Amazon Bedrock<br/>Claude 3 Sonnet + Titan Embed v2"]
        cw["CloudWatch<br/>logs, alarms, dashboard"]
        sns["SNS alarms topic"]
        iam["IAM: IRSA roles +<br/>GitHub OIDC role"]
    end

    gha(["GitHub Actions"]) -->|"OIDC AssumeRoleWithWebIdentity"| iam
    gha -->|"docker push (git SHA tag)"| ecr
    gha -->|"kubectl apply -k (EKS access entry)"| eks

    alb -->|"/ (target-type ip)"| fe
    alb -->|"/api (target-type ip)"| java
    fe -->|"/api/ proxy"| java
    java -->|"X-Internal-Api-Key"| ai
    java -->|"5432 TLS"| rds
    java -->|"IRSA"| s3
    ai -->|"IRSA InvokeModel"| bedrock
    ai -->|"IRSA (FAISS snapshots)"| s3
    ai --- pvc
    eso -->|"IRSA GetSecretValue"| sm
    priv -->|"S3 traffic"| s3ep --> s3
    priv -->|"egress 443"| nat
    eks -.pulls.-> ecr
    cwa --> cw
    rds --> cw
    cw --> sns
    kms -.encrypts.-> rds & s3 & sm
```

### Request paths

| Path | Hops |
|---|---|
| Static UI | Browser → ALB (`/`) → `frontend` pod (nginx serves Vite `dist`) |
| API | Browser → ALB (`/api`) → `backend-java` pod. (nginx also proxies `/api/` to `backend-java:8080` — used in Docker Compose; on EKS the ALB rule matches first) |
| AI chat | `backend-java` → `http://backend-ai:8000/ai/v1/chat` with `X-Internal-Api-Key` + `X-User-Id` → LangGraph → Bedrock |
| Report upload | `backend-java` → S3 (`reports/<userId>/<uuid>-<file>`, SSE-KMS) → async ingest → `backend-ai` → Titan embeddings → FAISS on EBS PVC (+ S3 snapshot under `faiss-index/<user_key>/`) |
| Secrets | Secrets Manager → External Secrets Operator → k8s Secret `healthai-secrets` → pod env vars |

---

## 2. Repository map for deployment

| Path | Purpose |
|---|---|
| `deploy/terraform/versions.tf` | Terraform ≥ 1.6, AWS provider `~> 5.80`, random `~> 3.6` |
| `deploy/terraform/providers.tf` | AWS provider with `default_tags` (Project, Environment, ManagedBy, Owner, **DataClass=PHI**) |
| `deploy/terraform/backend.tf` | Commented S3 + DynamoDB remote state template with bootstrap commands |
| `deploy/terraform/main.tf` | Wires modules: vpc → eks → rds, s3, ecr, secrets → iam → EKS access entry → observability |
| `deploy/terraform/variables.tf` / `outputs.tf` | Inputs (with validation) / outputs consumed by scripts & CI |
| `deploy/terraform/modules/{vpc,eks,rds,s3,ecr,secrets,iam,observability}` | Reusable modules |
| `deploy/terraform/envs/{dev,prod}.tfvars` | Environment sizing |
| `deploy/k8s/base/*` | Environment-agnostic manifests |
| `deploy/k8s/base/external-secrets/*` | Kustomize **Component** that swaps the placeholder Secret for an ExternalSecret |
| `deploy/k8s/overlays/dev/*` | Small footprint, in-cluster Postgres, mock AI, dev secrets, demo data (default Flyway locations) |
| `deploy/k8s/overlays/prod/*` | HA, RDS, Bedrock, S3, ESO, `aws` Spring profile, schema-only Flyway |
| `scripts/deploy-aws.sh` | One-shot: terraform → images → kubeconfig → Helm add-ons (LB Controller, ESO, metrics-server) → render → apply → rollout |
| `scripts/render-k8s.sh` | Placeholder substitution + `kustomize edit set image` |
| `scripts/smoke-test.sh` / `.ps1` | Health, login, authenticated GETs, nginx proxy, negative 401 check |
| `Makefile` | `tf-*`, `k8s-build`, `k8s-validate`, `deploy-aws` shortcuts |
| `.github/workflows/*` | CI, CD (build/scan/push + deploy), reusable deploy, CodeQL + Checkov |

---

## 3. Terraform: root module

### 3.1 Locals and data sources

```hcl
data "aws_caller_identity" "current" {}
data "aws_availability_zones" "available" { state = "available" }

locals {
  name       = "${var.project}-${var.environment}"          # e.g. healthai-dev
  account_id = data.aws_caller_identity.current.account_id
  azs        = slice(data.aws_availability_zones.available.names, 0, var.az_count)
}
```

`local.name` becomes the VPC name, EKS cluster name, RDS identifier and IAM role prefix — so the IRSA role for
the AI service in dev is `healthai-dev-backend-ai`, which matches the ARN patched into
`deploy/k8s/overlays/dev/kustomization.yaml`.

### 3.2 Module wiring (dependency graph)

```mermaid
flowchart LR
    vpc --> eks
    vpc --> rds
    eks -- node SG --> rds
    eks -- OIDC provider --> iam
    s3 -- bucket + KMS ARN --> iam
    secrets -- secret + KMS ARNs --> iam
    rds -- master secret + KMS --> iam
    ecr -- repo ARNs --> iam
    iam -- github role --> access["aws_eks_access_entry +<br/>policy association"]
    eks --> access
    eks --> obs[observability]
    rds --> obs
```

### 3.3 Root-level resources

| Resource | Purpose |
|---|---|
| `aws_eks_access_entry.github_actions` | Registers the GitHub Actions IAM role as an EKS principal (Access Entries API, not `aws-auth`) |
| `aws_eks_access_policy_association.github_actions` | Grants `AmazonEKSClusterAdminPolicy` cluster-wide. Comment in code: required because the bundle contains cluster-scoped objects (Namespace, StorageClass); tighten to `AmazonEKSEditPolicy` scoped to the namespace if those are pre-created |

### 3.4 Variables (highlights)

| Variable | Default | Notes |
|---|---|---|
| `environment` | — (required) | Validated ∈ `dev, staging, prod` |
| `aws_region` | `us-east-1` | Must offer Claude 3 Sonnet + Titan Embeddings v2 |
| `vpc_cidr` | `10.0.0.0/16` | Must match `ipBlock` CIDRs in `networkpolicies.yaml` |
| `az_count` | 3 | dev uses 2 |
| `single_nat_gateway` | `true` | prod sets `false` |
| `eks_public_access_cidrs` | `["0.0.0.0/0"]` | prod: restrict to VPN/CI CIDRs |
| `node_instance_types` / `node_capacity_type` | `["t3.large"]` / `ON_DEMAND` | dev uses SPOT |
| `db_*` | `db.t4g.medium`, 20 GiB → 100 GiB, single-AZ, 7-day backups, no deletion protection | prod overrides |
| `bedrock_chat_model_id` / `bedrock_embed_model_id` | `anthropic.claude-3-sonnet-20240229-v1:0` / `amazon.titan-embed-text-v2:0` | Feed IAM policy resource ARNs |
| `create_ecr_repositories`, `create_github_oidc_provider` | `true` | Account-wide singletons — set `false` in the second env if dev and prod share an account |
| `github_org` | — (required) | OIDC trust condition |
| `alarm_email` | `""` | Empty → no SNS email subscription |

### 3.5 Outputs (used by scripts and GitHub variables)

`aws_region`, `account_id`, `vpc_id`, `eks_cluster_name`, `eks_cluster_endpoint`, `configure_kubectl`,
`rds_endpoint`, `rds_master_secret_arn`, `reports_bucket_name`, `ecr_repository_urls`, `ecr_registry`,
`secret_names`, `irsa_backend_ai_role_arn`, `irsa_backend_java_role_arn`, `irsa_external_secrets_role_arn`,
`irsa_load_balancer_controller_role_arn`, `github_actions_role_arn`, `alarms_sns_topic_arn`,
`cloudwatch_dashboard_name`.

### 3.6 Remote state (`backend.tf`)

The S3 backend block is **commented out** so `terraform init` works without AWS bootstrap. To enable:

```bash
ACCOUNT_ID=$(aws sts get-caller-identity --query Account --output text)
aws s3api create-bucket --bucket healthai-tfstate-$ACCOUNT_ID --region us-east-1
aws s3api put-bucket-versioning --bucket healthai-tfstate-$ACCOUNT_ID \
  --versioning-configuration Status=Enabled
aws dynamodb create-table --table-name healthai-tf-locks \
  --attribute-definitions AttributeName=LockID,AttributeType=S \
  --key-schema AttributeName=LockID,KeyType=HASH --billing-mode PAY_PER_REQUEST
```

Then either uncomment the block, or let `deploy-aws.sh` pass `-backend-config` values when
`TF_STATE_BUCKET`/`TF_LOCK_TABLE` are exported. Use **one state key per environment**
(`healthai/dev/terraform.tfstate`, `healthai/prod/terraform.tfstate`).

> ⚠ Note: `deploy-aws.sh` passes `-backend-config` flags, which only take effect if a `backend "s3" {}` block
> exists. Uncomment (or add an empty `backend "s3" {}`) before relying on `TF_STATE_BUCKET`.

---

## 4. Terraform modules — every resource explained

### 4.1 `modules/vpc`

Wraps `terraform-aws-modules/vpc/aws ~> 5.16`.

| Setting | Value | Why |
|---|---|---|
| Private subnets | `cidrsubnet(cidr, 4, i)` → **/20 per AZ** (4,096 IPs) | VPC CNI gives every pod a VPC IP |
| Public subnets | `cidrsubnet(cidr, 8, 48+i)` → /24 | ALB + NAT only |
| Database subnets | `cidrsubnet(cidr, 8, 64+i)` → /24, own route table + subnet group | Isolated RDS tier |
| NAT | `enable_nat_gateway`, `single_nat_gateway` / `one_nat_gateway_per_az = !single` | Cost (dev) vs AZ-fault tolerance (prod) |
| DNS | hostnames + support on | Required by EKS / RDS endpoints |
| Flow logs | to CloudWatch, 60 s aggregation, 30-day retention, module-created IAM role | Network audit trail for PHI workloads |
| Subnet tags | public `kubernetes.io/role/elb=1`, private `kubernetes.io/role/internal-elb=1`, `kubernetes.io/cluster/<name>=shared` | AWS LB Controller subnet auto-discovery |

Extra resource: **`aws_vpc_endpoint.s3`** (Gateway type) attached to private route tables — S3 traffic
(reports, FAISS snapshots, ECR image layers, which are stored in S3) bypasses the NAT gateway → lower NAT data
processing cost and traffic stays on the AWS network.

Outputs: `vpc_id`, `vpc_cidr_block`, `private_subnet_ids`, `public_subnet_ids`, `database_subnet_ids`,
`database_subnet_group_name`.

Example CIDR layout for `10.0.0.0/16`, 3 AZs:

| Tier | AZ a | AZ b | AZ c |
|---|---|---|---|
| private | 10.0.0.0/20 | 10.0.16.0/20 | 10.0.32.0/20 |
| public | 10.0.48.0/24 | 10.0.49.0/24 | 10.0.50.0/24 |
| database | 10.0.64.0/24 | 10.0.65.0/24 | 10.0.66.0/24 |

### 4.2 `modules/eks`

Wraps `terraform-aws-modules/eks/aws ~> 20.31`.

| Area | Configuration |
|---|---|
| Endpoint | Public **and** private access; public restricted by `cluster_endpoint_public_access_cidrs` |
| IRSA | `enable_irsa = true` → creates the IAM OIDC provider for the cluster |
| Auth | `authentication_mode = "API_AND_CONFIG_MAP"`, `enable_cluster_creator_admin_permissions = true` (whoever runs `terraform apply` gets admin) |
| Control-plane logs | `api, audit, authenticator, controllerManager, scheduler` → CloudWatch, retention `log_retention_days`; secrets envelope encryption with a module-managed KMS key |
| Add-ons | `coredns`, `kube-proxy`, `vpc-cni` (**`enableNetworkPolicy = "true"`** — native NetworkPolicy enforcement, `before_compute`), `eks-pod-identity-agent`, `aws-ebs-csi-driver` (IRSA role), optional `amazon-cloudwatch-observability` (Container Insights, IRSA role) |
| Node group `default` | `AL2023_x86_64_STANDARD`, instance types/capacity/min/max/desired from vars, 50 GiB **encrypted gp3** root volume, label `workload=general` |
| IMDS | `http_tokens = required` (IMDSv2), `http_put_response_hop_limit = 1` → pods can't reach the node's instance profile; they must use IRSA |
| Node SG extra rule | TCP 9443 from the cluster SG → admission webhooks (LB Controller, External Secrets) |

IRSA helper roles created here (via `terraform-aws-modules/iam/aws//modules/iam-role-for-service-accounts-eks ~> 5.48`):

| Module | Role name | Service account | Policy |
|---|---|---|---|
| `ebs_csi_irsa` | `<cluster>-ebs-csi` | `kube-system:ebs-csi-controller-sa` | AWS EBS CSI policy |
| `cloudwatch_irsa` (optional) | `<cluster>-cloudwatch-observability` | `amazon-cloudwatch:cloudwatch-agent` | CloudWatch observability policy |
| `lb_controller_irsa` | `<cluster>-aws-lb-controller` | `kube-system:aws-load-balancer-controller` | AWS LB Controller policy |

Outputs: cluster name/ARN/endpoint/CA, `oidc_provider_arn`, `oidc_provider` (issuer without `https://`, used in
trust conditions), node and cluster SG IDs, `lb_controller_role_arn`.

### 4.3 `modules/rds`

| Resource | Details |
|---|---|
| `aws_kms_key.rds` + alias `alias/<name>-rds` | Rotation enabled, 30-day deletion window. Encrypts storage, Performance Insights and the master secret |
| `aws_security_group.rds` | "PostgreSQL access from EKS nodes only" |
| `aws_vpc_security_group_ingress_rule.from_eks` | TCP 5432 from each SG in `allowed_security_group_ids` (the EKS **node** SG). No CIDR rules |
| `aws_db_parameter_group.this` (`postgres16`) | `rds.force_ssl=1` (TLS mandatory), `log_min_duration_statement=1000` (slow queries > 1 s), `log_connections=1`, `shared_preload_libraries=pg_stat_statements` (pending-reboot); `create_before_destroy` |
| `aws_iam_role.monitoring` + attachment | Enhanced Monitoring (OS metrics every 60 s) |
| `aws_db_instance.this` | PostgreSQL `16`, `db_name/username = healthai`, **`manage_master_user_password = true`** (RDS generates and rotates the password in Secrets Manager — Terraform never sees it), gp3 storage with autoscaling to `max_allocated_storage`, encrypted with the CMK, `multi_az` var, `publicly_accessible = false`, IAM DB auth enabled, backups `03:00-04:00` UTC with `backup_retention_days`, maintenance `sun:04:30-05:30`, `copy_tags_to_snapshot`, `delete_automated_backups = false`, `deletion_protection` var, `skip_final_snapshot = !deletion_protection` with `final_snapshot_identifier = <name>-final`, Performance Insights (7 days, KMS), CloudWatch log exports `postgresql` + `upgrade`, auto minor upgrades, `apply_immediately = false` |

Outputs: `instance_id`, `address`, `endpoint`, `security_group_id`, `master_user_secret_arn`, `kms_key_arn`.

### 4.4 `modules/s3`

| Resource | Details |
|---|---|
| `aws_kms_key.s3` + alias | Dedicated CMK with rotation |
| `aws_s3_bucket.reports` | Name `healthai-<env>-reports-<account_id>`; `force_destroy` var (default `false`) |
| `aws_s3_bucket_ownership_controls` | `BucketOwnerEnforced` — ACLs disabled |
| `aws_s3_bucket_public_access_block` | All four blocks `true` |
| `aws_s3_bucket_versioning` | Enabled (recover overwritten/deleted reports) |
| `aws_s3_bucket_server_side_encryption_configuration` | Default `aws:kms` with the CMK, `bucket_key_enabled = true` (fewer KMS calls → lower cost) |
| `aws_s3_bucket_lifecycle_configuration` | `reports/` → STANDARD_IA at 30 d, GLACIER_IR at 180 d, noncurrent versions expire after `noncurrent_version_expiration_days` (90); `faiss-index/` noncurrent versions expire after 14 d; abort incomplete multipart uploads after 7 d (whole bucket) |
| `aws_s3_bucket_policy` | **Deny** any `s3:*` when `aws:SecureTransport = false`, and when `s3:TlsVersion < 1.2` |

> Key layout: the Java service stores reports under `reports/<userId>/<uuid>-<fileName>` (`ReportServiceImpl`)
> and the AI service writes FAISS snapshots under `faiss-index/<user_key>/` (`vector_store.py`), so the
> lifecycle filters `reports/` and `faiss-index/` match the real objects.
>
> Encryption: `S3FileStorageService` does **not** set `serverSideEncryption` on `PutObject`, so every object
> inherits the bucket default — **SSE-KMS with the dedicated CMK** (with an S3 bucket key).

### 4.5 `modules/ecr`

| Resource | Details |
|---|---|
| `aws_ecr_repository.this` (`for_each` over `frontend`, `backend-java`, `backend-ai` when `create = true`) | Names `healthai/<service>`, **`IMMUTABLE` tags**, scan on push, KMS encryption (AWS-managed key), `force_delete` var (default false) |
| `aws_ecr_lifecycle_policy.this` | Expire untagged images after 7 days; keep only the last `max_image_count` (50) images |

Outputs are **derived from names**, not from the resources, so they're valid even when `create = false`
(second environment in the same account reusing the repositories).

### 4.6 `modules/secrets`

| Resource | Details |
|---|---|
| `aws_kms_key.secrets` + alias `alias/healthai-<env>-secrets` | CMK with rotation |
| `random_bytes.jwt` (48 bytes = 384 bits) | `secret_string = random_bytes.jwt.base64` → `healthai/<env>/jwt-secret`. Java's `JwtService` requires a base64 key ≥ 256 bits |
| `random_password.internal_api_key` (48 chars, no specials) | `healthai/<env>/internal-api-key` (Java → Python `X-Internal-Api-Key`) |
| `aws_secretsmanager_secret` ×2 + `_version` ×2 | KMS-encrypted; `recovery_window_in_days` (0 in dev = immediate delete; 30 in prod) |

> Generated values are stored in Terraform **state** (as with any `random_*` resource) — protect the state
> bucket (encryption, versioning, restricted IAM).

### 4.7 `modules/iam`

**IRSA trust policy** (`data.aws_iam_policy_document.irsa_trust`, one per SA in
`["backend-ai", "backend-java", "external-secrets"]`):

```hcl
actions = ["sts:AssumeRoleWithWebIdentity"]
principals { type = "Federated", identifiers = [var.oidc_provider_arn] }
condition { test = "StringEquals", variable = "${oidc}:sub", values = ["system:serviceaccount:healthai:<sa>"] }
condition { test = "StringEquals", variable = "${oidc}:aud", values = ["sts.amazonaws.com"] }
```

| Role | Permissions (least privilege) |
|---|---|
| `<name>-backend-ai` | `bedrock:InvokeModel`, `bedrock:InvokeModelWithResponseStream` on **only** the two foundation-model ARNs (`arn:aws:bedrock:<region>::foundation-model/<id>`); `s3:ListBucket` on the bucket; `s3:Get/Put/DeleteObject` on `bucket/*`; `kms:Decrypt`, `kms:GenerateDataKey` on the S3 CMK |
| `<name>-backend-java` | Same S3 + KMS; `secretsmanager:GetSecretValue`, `DescribeSecret` on the app secrets **and** the RDS master secret; `kms:Decrypt` on the secrets/RDS CMKs |
| `<name>-external-secrets` | `GetSecretValue`, `DescribeSecret`, `ListSecretVersionIds` on the same secret ARNs; `kms:Decrypt` on their keys |
| `<name>-github-actions` | `ecr:GetAuthorizationToken` (`*` — API requirement); push/pull actions on the three repo ARNs; `eks:DescribeCluster`, `eks:ListClusters` on the cluster ARN. Kubernetes permissions come from the EKS access entry, not IAM |

**GitHub OIDC provider** (`aws_iam_openid_connect_provider.github`, optional): URL
`https://token.actions.githubusercontent.com`, audience `sts.amazonaws.com`. Trust conditions on the role:

* `aud == sts.amazonaws.com`
* `sub` **StringLike** one of `repo:<org>/<repo>:ref:refs/heads/main`, `repo:<org>/<repo>:ref:refs/tags/v*`,
  `repo:<org>/<repo>:environment:*`.

`max_session_duration = 3600`.

### 4.8 `modules/observability`

| Resource | Details |
|---|---|
| `aws_cloudwatch_log_group.application` | `/healthai/<name>/application`, `log_retention_days` |
| `aws_cloudwatch_log_group.audit` | `/healthai/<name>/audit`, retention `max(log_retention_days, 365)` — PHI access audit trail |
| `aws_sns_topic.alarms` | KMS-encrypted with `alias/aws/sns` |
| `aws_sns_topic_subscription.email` | Only when `alarm_email != ""` (confirm the email!) |
| `aws_cloudwatch_metric_alarm.rds_cpu` | `CPUUtilization` avg > 80 % for 3×5 min → SNS (alarm + OK) |
| `…rds_free_storage` | `FreeStorageSpace` min < 20 % of allocated (bytes) for 2×5 min; missing data = breaching |
| `…rds_freeable_memory` | `FreeableMemory` < 256 MiB for 3×5 min |
| `…rds_connections` | `DatabaseConnections` max > 150 for 2×5 min ("connection pool leak?") |
| `aws_cloudwatch_dashboard.platform` | Widgets: RDS CPU/connections; RDS free storage/memory; EKS node CPU/memory % (ContainerInsights); pod restarts + running pods in `healthai`; Logs Insights table of `ERROR` lines from `/aws/containerinsights/<cluster>/application` |

> The two custom log groups are created for future use — the pods' stdout is shipped by Fluent Bit to
> `/aws/containerinsights/<cluster>/application`, which is what the dashboard queries.

---

## 5. Environment variables files (`envs/*.tfvars`)

| Setting | `dev.tfvars` | `prod.tfvars` |
|---|---|---|
| AZs / NAT | 2 / single NAT | 3 / NAT per AZ |
| EKS API CIDRs | `0.0.0.0/0` (comment: restrict) | `203.0.113.0/24` (**CHANGE** to VPN/CI egress) |
| Nodes | `t3.large`, `t3a.large` **SPOT**, min 1 / desired 2 / max 3 | `m6i.xlarge` ON_DEMAND, 3 / 3 / 9 |
| RDS | `db.t4g.small`, 20→50 GiB, single-AZ, 3-day backups, no deletion protection | `db.r6g.large`, 100→500 GiB, **Multi-AZ**, 30-day backups, deletion protection |
| ECR / OIDC provider | create | create (set both `false` if same account as dev) |
| `github_org` | `your-github-org` | `your-github-org` (**must edit**) |
| Secret recovery window | 0 days | 30 days |
| Log retention | 14 days | 90 days |
| Alarm email | none | `oncall@healthai.example.com` |

---

## 6. Step-by-step deployment

### 6.0 Overview

```mermaid
flowchart LR
    A[Prereqs & IAM] --> B[Bedrock model access]
    B --> C[State bucket - optional]
    C --> D[terraform init/plan/apply]
    D --> E[kubeconfig]
    E --> F[Helm: AWS LB Controller<br/>+ External Secrets + metrics-server]
    F --> G[Build & push images to ECR]
    G --> H[render-k8s.sh placeholders]
    H --> I[kubectl apply -k overlay]
    I --> J[Verify rollouts]
    J --> K[DNS + smoke test]
```

`scripts/deploy-aws.sh <dev|prod>` automates **D → J**. The manual steps below show what it does, so you can
debug each stage.

### 6.1 Prerequisites

| Tool | Version guidance | Used by |
|---|---|---|
| AWS CLI v2 | recent | everything |
| Terraform | ≥ 1.6 (CI uses 1.9.8) | infra |
| kubectl | within ±1 minor of EKS 1.30 | deploy |
| kustomize | 5.x (CI installs 5.4.3) | `render-k8s.sh` (`kustomize edit set image`) |
| Helm | 3.x | LB Controller, ESO, metrics-server |
| Docker (+ buildx) | recent | images (`--platform linux/amd64` — nodes are x86_64) |
| git, bash | — | scripts (Windows: Git Bash or WSL) |

AWS permissions: the identity running Terraform needs rights to create VPC, EKS, IAM (roles, OIDC providers),
RDS, KMS, S3, ECR, Secrets Manager, CloudWatch, SNS. Use an admin-like role in a sandbox account for learning;
in organisations, use a dedicated deployment role.

```bash
aws sts get-caller-identity        # confirm account
aws configure get region           # or export AWS_REGION=us-east-1
```

Also edit `deploy/terraform/envs/<env>.tfvars`: `github_org`, `github_repo`, `eks_public_access_cidrs`,
`alarm_email`.

### 6.2 Enable Amazon Bedrock model access

Bedrock foundation models must be enabled per account and region before `InvokeModel` succeeds (otherwise
`AccessDeniedException`, even with correct IAM).

1. AWS Console → **Amazon Bedrock** → region `us-east-1` → **Model access** → *Modify model access*.
2. Enable **Anthropic Claude 3 Sonnet** (`anthropic.claude-3-sonnet-20240229-v1:0`) — Anthropic models require a
   short use-case form — and **Amazon Titan Text Embeddings V2** (`amazon.titan-embed-text-v2:0`).
3. Verify:

```bash
aws bedrock list-foundation-models --region us-east-1 \
  --query "modelSummaries[?modelId=='anthropic.claude-3-sonnet-20240229-v1:0' || modelId=='amazon.titan-embed-text-v2:0'].modelId"

aws bedrock-runtime invoke-model --region us-east-1 \
  --model-id amazon.titan-embed-text-v2:0 \
  --body '{"inputText":"hello"}' --cli-binary-format raw-in-base64-out out.json && head -c 200 out.json
```

If you change models, update `bedrock_chat_model_id` / `bedrock_embed_model_id` (IAM) **and**
`BEDROCK_CHAT_MODEL_ID` / `BEDROCK_EMBED_MODEL_ID` in the kustomize ConfigMap.

### 6.3 Terraform init / plan / apply (per environment)

```bash
cd deploy/terraform

# Local state (learning) ...
terraform init
# ... or remote state (team), after uncommenting backend.tf
terraform init -reconfigure \
  -backend-config="bucket=healthai-tfstate-<account-id>" \
  -backend-config="key=healthai/dev/terraform.tfstate" \
  -backend-config="dynamodb_table=healthai-tf-locks" -backend-config="encrypt=true"

terraform fmt -check -recursive
terraform validate
terraform plan  -var-file=envs/dev.tfvars -out=tfplan
terraform apply tfplan                  # ~20-30 min (EKS + RDS dominate)
```

Makefile equivalents: `make tf-plan ENV=dev`, `make tf-apply`.

For **prod**, use a separate state key (`healthai/prod/terraform.tfstate`) — ideally a separate AWS account.
If dev and prod share an account, set `create_ecr_repositories = false` and `create_github_oidc_provider = false`
in `prod.tfvars` (singletons already owned by dev) **and** change `vpc_cidr` if you plan to peer.

Capture outputs:

```bash
terraform output
terraform output -raw configure_kubectl
terraform output -raw github_actions_role_arn
```

### 6.4 Configure kubectl

```bash
aws eks update-kubeconfig --region us-east-1 --name healthai-dev
kubectl get nodes -o wide
kubectl get pods -n kube-system         # coredns, aws-node, ebs-csi, (cloudwatch agent in amazon-cloudwatch)
```

The Terraform caller has cluster-admin through `enable_cluster_creator_admin_permissions`. Other humans need
their own `aws_eks_access_entry`.

### 6.5 Install the AWS Load Balancer Controller, External Secrets Operator and metrics-server

(Exactly what `deploy-aws.sh` runs.)

```bash
CLUSTER=$(terraform -chdir=deploy/terraform output -raw eks_cluster_name)
VPC_ID=$(terraform -chdir=deploy/terraform output -raw vpc_id)
LB_ROLE=$(terraform -chdir=deploy/terraform output -raw irsa_load_balancer_controller_role_arn)

helm repo add eks https://aws.github.io/eks-charts
helm repo add external-secrets https://charts.external-secrets.io
helm repo add metrics-server https://kubernetes-sigs.github.io/metrics-server/
helm repo update

helm upgrade --install aws-load-balancer-controller eks/aws-load-balancer-controller \
  -n kube-system \
  --set clusterName="$CLUSTER" --set region=us-east-1 --set vpcId="$VPC_ID" \
  --set serviceAccount.create=true --set serviceAccount.name=aws-load-balancer-controller \
  --set "serviceAccount.annotations.eks\.amazonaws\.com/role-arn=$LB_ROLE" \
  --wait

helm upgrade --install external-secrets external-secrets/external-secrets \
  -n external-secrets --create-namespace --set installCRDs=true --wait

# HorizontalPodAutoscalers need the resource metrics API (metrics.k8s.io)
helm upgrade --install metrics-server metrics-server/metrics-server -n kube-system --wait

kubectl get deploy -n kube-system aws-load-balancer-controller metrics-server
kubectl get crd | grep external-secrets
kubectl top nodes                                   # works once metrics-server is ready
```

> These add-ons are **not** installed by the CD pipeline; run them once per cluster (manually or via
> `deploy-aws.sh`) before the first `kubectl apply`. The prod overlay needs the ESO CRDs
> (`SecretStore`, `ExternalSecret`) — `--dry-run=server` fails without them.

### 6.6 Request a TLS certificate (ACM)

The Ingress listens on 80 and 443 with `ssl-redirect: "443"` and requires a certificate ARN:

```bash
aws acm request-certificate --domain-name dev.healthai.example.com \
  --validation-method DNS --region us-east-1
# add the CNAME validation record in your DNS, wait for ISSUED
```

Export `ACM_CERT_ARN` and `APP_HOST` for the render step.

### 6.7 Build and push images to ECR

```bash
REGISTRY=$(terraform -chdir=deploy/terraform output -raw ecr_registry)
TAG=$(git rev-parse --short=12 HEAD)

aws ecr get-login-password --region us-east-1 | docker login --username AWS --password-stdin "$REGISTRY"
for svc in frontend backend-java backend-ai; do
  docker build --platform linux/amd64 -t "$REGISTRY/healthai/$svc:$TAG" "./$svc"
  docker push "$REGISTRY/healthai/$svc:$TAG"
done
```

Tags are **immutable**: pushing the same tag twice fails. `deploy-aws.sh` therefore (a) skips images that
already exist and (b) appends `-dirty-<epoch>` when the working tree has uncommitted changes.

### 6.8 Render placeholders with `render-k8s.sh`

The manifests contain placeholders so they're safe to commit:

| Placeholder | Where | Replaced with |
|---|---|---|
| `ACCOUNT_ID` | image names, IRSA ARNs, bucket name | `$ACCOUNT_ID` |
| `arn:aws:acm:us-east-1:ACCOUNT_ID:certificate/CERT_ID` | `ingress.yaml`, prod overlay | `$ACM_CERT_ARN` |
| `RDS_ENDPOINT` | prod `DB_URL` | `$RDS_ENDPOINT` |
| `RDS_MASTER_SECRET_ARN` | `externalsecret.yaml` | `$RDS_MASTER_SECRET_ARN` |
| `healthai-<env>-reports-ACCOUNT_ID` | prod `S3_BUCKET` | `$REPORTS_BUCKET` |
| `healthai.example.com` / `<env>.healthai.example.com` | Ingress host, CORS | `$APP_HOST` |
| `us-east-1` | everywhere | `$AWS_REGION` |
| `newTag: dev/prod` | overlay `images:` | `kustomize edit set image healthai-<svc>=<registry>/healthai/<svc>:<IMAGE_TAG>` |

Rules worth knowing:

* Required env: `ACCOUNT_ID`, `IMAGE_TAG`; everything else optional (an empty value skips that substitution).
* Substitution order matters: the cert ARN is replaced **before** the generic `ACCOUNT_ID` replacement.
* It edits files **in place** — `deploy-aws.sh` copies `deploy/k8s` to `.deploy-build/k8s` first; CI edits the
  ephemeral checkout. Don't run it against your working copy unless you intend to.

```bash
export ACCOUNT_ID=$(aws sts get-caller-identity --query Account --output text)
export IMAGE_TAG=$TAG AWS_REGION=us-east-1
export ACM_CERT_ARN=arn:aws:acm:us-east-1:$ACCOUNT_ID:certificate/xxxx
export APP_HOST=dev.healthai.example.com
export RDS_ENDPOINT=$(terraform -chdir=deploy/terraform output -raw rds_endpoint)
export RDS_MASTER_SECRET_ARN=$(terraform -chdir=deploy/terraform output -raw rds_master_secret_arn)
export REPORTS_BUCKET=$(terraform -chdir=deploy/terraform output -raw reports_bucket_name)

rm -rf .deploy-build && mkdir .deploy-build && cp -R deploy/k8s .deploy-build/k8s
bash scripts/render-k8s.sh dev .deploy-build/k8s
kustomize build .deploy-build/k8s/overlays/dev | less     # inspect
```

### 6.9 Apply the overlay

```bash
kubectl apply -k .deploy-build/k8s/overlays/dev --dry-run=server
kubectl apply -k .deploy-build/k8s/overlays/dev
for d in backend-ai backend-java frontend; do
  kubectl -n healthai rollout status deployment/$d --timeout=10m
done
```

### 6.10 Verify

```bash
kubectl -n healthai get pods,svc,ingress,hpa,pdb,pvc
kubectl -n healthai get externalsecret,secretstore            # prod: STATUS SecretSynced / Valid
kubectl -n healthai logs deploy/backend-java | grep -i flyway  # migrations applied
kubectl -n healthai logs deploy/backend-ai | head               # provider=bedrock (prod) / mock (dev)
kubectl -n healthai get ingress healthai \
  -o jsonpath='{.status.loadBalancer.ingress[0].hostname}'; echo
```

Point a DNS CNAME (or Route 53 alias) for `APP_HOST` at the ALB hostname.

### 6.11 Smoke test

```bash
FRONTEND_URL=https://dev.healthai.example.com \
API_URL=https://dev.healthai.example.com \
AI_URL= ./scripts/smoke-test.sh
```

Checks: frontend `/`, `/actuator/health` contains `"UP"`, login as `demo@healthai.com` returns an
`accessToken`, `GET /users/me`, `/dashboard/summary`, `/doctors`, `/medications?active=true` return 200,
the nginx proxy path `/api/v1/users/me` returns 200, and an unauthenticated call returns 401/403. `AI_URL` is
empty because `backend-ai` is not exposed publicly.

> The demo user only exists where Flyway loads `db/sample-data` (local, Docker Compose and the **dev** overlay).
> Prod runs schema-only migrations (`FLYWAY_LOCATIONS=classpath:db/migration`), so against prod either register
> a test user and pass `SMOKE_EMAIL`/`SMOKE_PASSWORD`, or rely on the in-cluster health check below.

In-cluster check (what CD does):

```bash
kubectl -n healthai run smoke --rm -i --restart=Never --image=curlimages/curl:8.10.1 \
  --labels=app=frontend -- curl -fsS http://backend-java:8080/actuator/health
```

### 6.12 One-shot alternative

```bash
export ACM_CERT_ARN=... APP_HOST=dev.healthai.example.com AUTO_APPROVE=false
./scripts/deploy-aws.sh dev                   # or: make deploy-aws ENV=dev
./scripts/deploy-aws.sh prod --skip-terraform # infra already applied
./scripts/deploy-aws.sh dev --skip-build      # redeploy manifests only
```

### 6.13 Wire up GitHub Actions (after infra exists)

Repository → Settings → Secrets and variables → **Actions → Variables**:

| Scope | Variable | Value |
|---|---|---|
| Repository | `AWS_REGION` | `us-east-1` |
| Repository | `AWS_ACCOUNT_ID` | ECR-owning account |
| Repository | `AWS_ECR_ROLE_ARN` | `terraform output -raw github_actions_role_arn` (ECR-owning stack) |
| Environment `dev` / `prod` | `AWS_ROLE_ARN` | that env's `github_actions_role_arn` |
| ″ | `EKS_CLUSTER_NAME` | `healthai-dev` / `healthai-prod` |
| ″ | `APP_HOST`, `ACM_CERT_ARN` | host + cert |
| ″ | `RDS_ENDPOINT`, `RDS_MASTER_SECRET_ARN`, `REPORTS_BUCKET` | Terraform outputs |

Environments → `prod` → **Required reviewers** (manual approval) and optionally deployment branch/tag rules
(`v*`).

---

## 7. Kubernetes manifests — every file explained

### 7.1 `base/kustomization.yaml`

* `namespace: healthai` applied to everything.
* `labels` adds `app.kubernetes.io/part-of: healthai-platform` and `managed-by: kustomize` **without** touching
  selectors (`includeSelectors: false` — selectors are immutable on Deployments).
* `resources`: namespace, storageclass, serviceaccounts, secret, pvc-faiss, backend-ai, backend-java, frontend,
  hpa, pdb, networkpolicies, ingress.
* `configMapGenerator` `healthai-config` — the generated name gets a **content hash suffix**, so changing any
  literal changes the name referenced by `envFrom` → automatic rolling restart. Literals: region, Java
  (`DB_URL`, JWT TTLs, `AI_SERVICE_URL=http://backend-ai:8000`, storage, CORS, `SPRING_PROFILES_ACTIVE=docker` (prod: `docker,aws`),
  `JAVA_TOOL_OPTIONS=-XX:MaxRAMPercentage=75 -XX:+ExitOnOutOfMemoryError`), Python (`AI_PROVIDER=mock`, Bedrock
  model ids, `FAISS_INDEX_DIR=/data/faiss`, chunking, `RAG_TOP_K=4`, `LOG_LEVEL`).
* `images`: logical names `healthai-frontend|backend-java|backend-ai` (`newTag: latest`) — overlays set
  `newName` (ECR) and tags.

### 7.2 `base/namespace.yaml`

Pod Security Admission labels: `enforce: baseline`, `warn: restricted`, `audit: restricted`. App pods are
written to pass **restricted**; enforce stays baseline so the optional dev Postgres StatefulSet can run.

### 7.3 `base/storageclass.yaml`

`gp3` via `ebs.csi.aws.com`, `encrypted: "true"`, ext4, **`reclaimPolicy: Retain`** (deleting a PVC does not
delete patient vector data), `WaitForFirstConsumer` (volume created in the AZ where the pod is scheduled),
`allowVolumeExpansion: true`.

### 7.4 `base/serviceaccounts.yaml`

| SA | Annotation | Token |
|---|---|---|
| `backend-ai` | `eks.amazonaws.com/role-arn: …healthai-ENV-backend-ai`, `sts-regional-endpoints: "true"` | mounted |
| `backend-java` | `…healthai-ENV-backend-java` | mounted |
| `frontend` | none | `automountServiceAccountToken: false` |

The EKS pod identity webhook sees the annotation and injects `AWS_ROLE_ARN` + `AWS_WEB_IDENTITY_TOKEN_FILE`;
AWS SDKs (boto3, AWS SDK for Java v2) use them automatically.

### 7.5 `base/secret.yaml`

Template Secret `healthai-secrets` with `REPLACE_ME` values (`DB_USERNAME`, `DB_PASSWORD`, `JWT_SECRET`,
`INTERNAL_API_KEY`). Dev patches it; prod **deletes** it via the external-secrets component.

### 7.6 `base/pvc-faiss.yaml`

`faiss-index`, `ReadWriteOnce`, `gp3`, 10 Gi (dev 5 Gi, prod 50 Gi). EBS is single-node, hence the pod
affinity in `backend-ai.yaml`. Co-located replicas (and the uvicorn workers inside each pod) can safely share
the volume: `vector_store.py` serialises writes with a per-user `flock` and reloads an index when its
`store.json` changes on disk. Comment suggests EFS (RWX) or per-replica S3 snapshots for true scale-out.

### 7.7 `base/backend-ai.yaml`

| Field | Value | Why |
|---|---|---|
| replicas / strategy | 1, RollingUpdate `maxSurge 1, maxUnavailable 0` | Zero-downtime |
| `securityContext` (pod) | non-root uid/gid 10001, `fsGroup 10001` + `OnRootMismatch`, seccomp `RuntimeDefault` | Restricted PSS; volume ownership for the PVC |
| `podAffinity` required on `kubernetes.io/hostname` with self-selector | All replicas on the node that has the RWO volume |
| `envFrom` ConfigMap; `JWT_SECRET`, `INTERNAL_API_KEY` from Secret; `HOME=/tmp` | |
| resources | req 250m/768Mi, limit 1500m/2Gi (dev 100m/512Mi–1/1Gi; prod 500m/1Gi–2/3Gi) | |
| probes | startup `/health` every 5 s × 30 (150 s for FAISS load), liveness 15 s, readiness 10 s | |
| container `securityContext` | no privilege escalation, **read-only root FS**, drop ALL caps | |
| volumes | `faiss` PVC at `/data/faiss`, `tmp` emptyDir 1 Gi | |
| Service | ClusterIP `backend-ai:8000` | Internal only |

### 7.8 `base/backend-java.yaml`

| Field | Value |
|---|---|
| replicas | 2 (dev 1, prod 3) |
| Prometheus annotations | `prometheus.io/scrape: "true"`, path `/actuator/prometheus`, port 8080 |
| `topologySpreadConstraints` | maxSkew 1 across `topology.kubernetes.io/zone`, `ScheduleAnyway` |
| env | ConfigMap + Secret keys (`DB_USERNAME`, `DB_PASSWORD`, `JWT_SECRET`, `INTERNAL_API_KEY`), `MANAGEMENT_ENDPOINT_HEALTH_PROBES_ENABLED=true`, `SERVER_SHUTDOWN=graceful` |
| resources | 250m/512Mi → 1 CPU/1Gi (prod 500m/1Gi → 2/2Gi); JVM sized by `MaxRAMPercentage=75` |
| probes | startup `/actuator/health/liveness` × 36 at 5 s (3 min for Flyway + JVM warm-up); liveness; readiness `/actuator/health/readiness` |
| `preStop` | `sleep 10` — lets the ALB/endpoints deregister the pod before Spring starts graceful shutdown; `terminationGracePeriodSeconds: 45` |
| security | non-root 10001, read-only root FS, `/tmp` emptyDir 2 Gi |
| Service | ClusterIP 8080 with `alb.ingress.kubernetes.io/healthcheck-path: /actuator/health/readiness` (target-group health check for the `/api` rule) |

### 7.9 `base/frontend.yaml`

nginx image as uid 101 listening on **8080** (`NGINX_PORT=8080`, `BACKEND_URL=http://backend-java:8080`),
Service port 80 → `targetPort: http`. `automountServiceAccountToken: false`, read-only root FS with emptyDirs
for `/var/cache/nginx`, `/etc/nginx/conf.d` (template output) and `/tmp`. Tiny resources (50m/64Mi →
250m/128Mi). Probes hit `/` (the image also exposes `/healthz`).

### 7.10 `base/hpa.yaml`

| HPA | min/max (base → dev → prod) | Metrics | Behaviour |
|---|---|---|---|
| `backend-java` | 2/6 → 1/2 → 3/12 | CPU 70 %, memory 80 % | scale up ≤ 100 %/min after 30 s; scale down 1 pod/min after 5 min |
| `backend-ai` | 1/4 → 1/2 → 2/4 | CPU 65 % | +1 pod/min after 60 s; −1 pod/2 min after 5 min |

Requires **metrics-server** (Container Insights does not provide the `metrics.k8s.io` API). `deploy-aws.sh`
installs it with Helm (§6.5, chart repo `https://kubernetes-sigs.github.io/metrics-server/`); if
`kubectl get hpa` shows `<unknown>` targets on a cluster set up another way, install it the same way (or via the
EKS `metrics-server` community add-on).

### 7.11 `base/pdb.yaml`

`backend-java` and `frontend`: `minAvailable: 1` (prod: backend-java `minAvailable: 2`; dev converts both to
`maxUnavailable: 1` so single-replica dev nodes can still drain). `backend-ai`: `maxUnavailable: 1`.

### 7.12 `base/networkpolicies.yaml` (zero-trust)

| Policy | Selects | Allows |
|---|---|---|
| `default-deny-all` | all pods | nothing (Ingress + Egress) |
| `allow-dns-egress` | all pods | UDP/TCP 53 to `kube-dns` in `kube-system` |
| `frontend-ingress` | `app=frontend` | TCP 8080 from `10.0.0.0/16` (ALB with target-type ip + kubelet probes) |
| `frontend-egress` | `app=frontend` | TCP 8080 to `app=backend-java` |
| `backend-java-ingress` | `app=backend-java` | TCP 8080 from `app=frontend`, from `10.0.0.0/16`, from namespace `monitoring` (Prometheus) |
| `backend-java-egress` | `app=backend-java` | TCP 8000 → `backend-ai`; TCP 5432 → `10.0.0.0/16` (RDS); TCP 443 → `0.0.0.0/0` (S3/STS/Secrets Manager) |
| `backend-ai-ingress` | `app=backend-ai` | TCP 8000 only from `backend-java` |
| `backend-ai-egress` | `app=backend-ai` | TCP 443 → `0.0.0.0/0` (Bedrock, S3, STS) |

Enforced by the VPC CNI (`enableNetworkPolicy = "true"`). The `10.0.0.0/16` literal must equal
`var.vpc_cidr` — patch it in an overlay if you change the VPC.

### 7.13 `base/ingress.yaml`

`ingressClassName: alb`, annotations: `scheme: internet-facing`, `target-type: ip` (ALB → pod IPs directly),
`group.name: healthai` (dev overlay: `healthai-dev`), `listen-ports` 80 + 443, `ssl-redirect: "443"`,
`certificate-arn` (placeholder), `ssl-policy: ELBSecurityPolicy-TLS13-1-2-2021-06`, health check `/`,
15 s interval, success `200-399`, `idle_timeout.timeout_seconds=120` (long AI calls) and
`routing.http.drop_invalid_header_fields.enabled=true`, tag `Project=healthai`. Rules: host
`healthai.example.com`; `/api` (Prefix) → `backend-java:8080`; `/` → `frontend:80`. The prod overlay comment
recommends attaching a WAFv2 web ACL (`alb.ingress.kubernetes.io/wafv2-acl-arn`).

### 7.14 `base/external-secrets/` (Kustomize **Component**)

| File | Content |
|---|---|
| `kustomization.yaml` | `kind: Component`; resources below; **`$patch: delete`** of the template Secret |
| `serviceaccount.yaml` | `external-secrets` SA annotated with `…healthai-ENV-external-secrets` IRSA role |
| `secretstore.yaml` | Namespaced `SecretStore` `aws-secrets-manager`: provider AWS `SecretsManager`, region, auth via `jwt.serviceAccountRef: external-secrets` (IRSA) |
| `externalsecret.yaml` | `refreshInterval: 1h`; target Secret `healthai-secrets` (`creationPolicy: Owner`, `deletionPolicy: Retain`); `DB_USERNAME`/`DB_PASSWORD` ← `RDS_MASTER_SECRET_ARN` properties `username`/`password`; `JWT_SECRET` ← `healthai/ENV/jwt-secret`; `INTERNAL_API_KEY` ← `healthai/ENV/internal-api-key` |

```mermaid
sequenceDiagram
    participant TF as Terraform
    participant SM as Secrets Manager
    participant ESO as External Secrets Operator
    participant K as k8s Secret healthai-secrets
    participant Pod as backend-java pod
    TF->>SM: create jwt-secret, internal-api-key (random)
    Note over SM: RDS creates rds!db-... master secret<br/>(manage_master_user_password)
    ESO->>ESO: assume IRSA role (external-secrets SA)
    loop every 1h
        ESO->>SM: GetSecretValue x3
        ESO->>K: create/update keys
    end
    Pod->>K: env from secretKeyRef (read at container start)
```

> Env vars are read **at container start**. When RDS rotates the master password (RDS-managed rotation, default
> every 7 days), ESO updates the Secret within an hour but running pods keep the old value until restarted.
> Options: add [Reloader](https://github.com/stakater/Reloader) annotations, mount the Secret as a file, or use a
> dedicated app DB user with IAM auth (`iam_database_authentication_enabled = true` is already on).

### 7.15 `overlays/dev`

* Adds `postgres.yaml`: **in-cluster PostgreSQL 16 StatefulSet** (non-root uid 70, read-only root FS, 10 Gi gp3
  `volumeClaimTemplate`, `pg_isready` probes), headless Service `postgres`, NetworkPolicies allowing
  `backend-java → postgres:5432`.
* ConfigMap merge: `DB_URL=jdbc:postgresql://postgres:5432/healthai`, `AI_PROVIDER=mock`, `STORAGE_TYPE=local`,
  CORS `https://dev.healthai.example.com`, `LOG_LEVEL=DEBUG`.
* Images → ECR `…/healthai/<svc>:dev` (CD overrides with the SHA).
* Replicas 1 each; HPA/PDB relaxed; Ingress host `dev.healthai.example.com`, group `healthai-dev`; IRSA ARNs
  `healthai-dev-*`; FAISS PVC 5 Gi; resource patches; `patch-secrets.yaml` with throwaway values matching
  docker-compose defaults.

> ⚠ Note: `dev.tfvars` still provisions an RDS instance, S3 bucket and Bedrock IAM, but the dev overlay uses
> in-cluster Postgres, local storage and the mock AI provider. That's cheap to *run* but you pay for an idle
> RDS. Either point dev at RDS/S3/Bedrock (copy the prod ConfigMap + ESO component) or skip RDS for dev.

### 7.16 `overlays/prod`

* `components: [../../base/external-secrets]`.
* ConfigMap merge: `DB_URL=jdbc:postgresql://RDS_ENDPOINT:5432/healthai?sslmode=require`,
  **`SPRING_PROFILES_ACTIVE=docker,aws`**, **`FLYWAY_LOCATIONS=classpath:db/migration`** (schema only — the demo
  users/data in `db/sample-data` never reach prod), **`AI_PROVIDER=bedrock`**, `STORAGE_TYPE=s3`,
  `S3_BUCKET=healthai-prod-reports-ACCOUNT_ID` (used by Java for
  reports and by Python for FAISS snapshots), CORS `https://healthai.example.com`, `LOG_LEVEL=INFO`.
* Replicas: frontend 3, backend-java 3, backend-ai 2; HPA java 3–12, ai 2–4; PDB java `minAvailable: 2`.
* Ingress host + cert ARN; IRSA ARNs `healthai-prod-*` for backend-ai, backend-java, external-secrets;
  ExternalSecret keys `healthai/prod/*`; FAISS PVC 50 Gi; resource patches.

> With the `aws` profile active, `application-aws.yml` applies in prod: Hikari pool 20, `STORAGE_TYPE` default
> `s3`, `forward-headers-strategy: native`, and `spring.flyway.locations` defaulting to
> `classpath:db/migration` (the explicit `FLYWAY_LOCATIONS` literal pins the same value).

Render locally without a cluster: `make k8s-build ENV=prod` / `kubectl kustomize deploy/k8s/overlays/prod`.
Validate: `make k8s-validate` (kubeconform).

---

## 8. CI/CD pipeline

### 8.1 Workflows at a glance

| Workflow | Trigger | Jobs |
|---|---|---|
| `ci.yml` | PRs, pushes to `main`/`develop`, manual | `backend-java` (`mvnw -B verify`, test reports), `backend-ai` (ruff + pytest with coverage, `AI_PROVIDER=mock`), `frontend` (npm ci, lint, test, build), `terraform` (fmt -check, init -backend=false, validate), `k8s-manifests` (kustomize every overlay + kubeconform with CRD catalog), `docker-build` matrix (no push, GHA cache) + `docker compose config` |
| `cd.yml` | push to `main`, tags `v*`, manual | `build-push` matrix → `deploy-dev` → `deploy-prod` (tags/manual only) |
| `deploy-env.yml` | `workflow_call` | Reusable deploy for one environment |
| `codeql.yml` | push/PR to `main`, weekly cron | CodeQL (`java-kotlin`, `python`, `javascript-typescript`, `actions`; `security-extended`), Checkov IaC scan (terraform + kubernetes, SARIF, `soft_fail`) |
| `dependabot.yml` | weekly | maven (Spring grouped), pip (langchain/langgraph grouped), npm (MUI, testing grouped), docker (3 dirs), github-actions, terraform |

### 8.2 GitHub OIDC → AWS (no long-lived keys)

1. Workflow has `permissions: id-token: write`.
2. `aws-actions/configure-aws-credentials@v4` requests a GitHub OIDC JWT (`aud=sts.amazonaws.com`,
   `sub=repo:<org>/<repo>:ref:refs/heads/main` or `…:environment:dev`).
3. Calls `sts:AssumeRoleWithWebIdentity` on the role whose trust policy matches `aud` and `sub`.
4. Receives temporary credentials (≤ 1 h).

| Job | Role variable | Expected `sub` |
|---|---|---|
| `build-push` (no `environment`) | `vars.AWS_ECR_ROLE_ARN` | `ref:refs/heads/main` or `ref:refs/tags/v*` |
| `deploy` (in `deploy-env.yml`, `environment: dev|prod`) | env `vars.AWS_ROLE_ARN` | `environment:dev` / `environment:prod` |

> A manual `workflow_dispatch` from a non-`main` branch yields `sub=…:ref:refs/heads/<branch>`, which the trust
> policy rejects for `build-push` — run manual CD from `main`.

### 8.3 `cd.yml` → `build-push` (per service)

1. Assume ECR role, `amazon-ecr-login`.
2. **Idempotency:** `aws ecr describe-images --image-ids imageTag=$GITHUB_SHA` → skip everything if it exists
   (re-runs and tag builds of an already-built commit are free; immutable tags would reject a re-push anyway).
3. Buildx build with `load: true` (not pushed yet), OCI labels (`revision`, `source`), GHA cache.
4. **Trivy** scan → SARIF (CRITICAL,HIGH, ignore-unfixed) → upload to GitHub code scanning.
5. **Trivy gate**: fail on fixable **CRITICAL**.
6. `docker push` only if the gate passed — vulnerable images never reach ECR.

### 8.4 `deploy-env.yml` (reusable)

1. `environment: { name: <env>, url: https://<APP_HOST> }` → GitHub enforces environment protection rules
   (required reviewers on `prod`) **before** the job starts and exposes env-scoped variables.
2. OIDC as the env's deploy role; install kustomize 5.4.3; `aws eks update-kubeconfig`.
3. `render-k8s.sh <env> deploy/k8s` with variables → `kustomize build > rendered.yaml`, print image lines.
4. `kubectl apply -k … --dry-run=server` (schema, admission webhooks, CRDs validated by the API server).
5. `kubectl apply -k`.
6. `kubectl rollout status` for backend-ai, backend-java, frontend (10 min each).
7. **Rollback on failure:** `kubectl rollout undo` for all three Deployments (`if: failure()`).
8. In-cluster smoke test pod (`curlimages/curl`, labelled `app=frontend` so NetworkPolicies allow it) →
   `/actuator/health` with retries.
9. Upload `rendered.yaml` as an artifact (always) — exact audit of what was applied.

### 8.5 Promotion flow

```mermaid
sequenceDiagram
    autonumber
    actor Dev as Developer
    participant GH as GitHub
    participant CI as ci.yml
    participant CD as cd.yml build-push
    participant STS as AWS STS (OIDC)
    participant ECR as Amazon ECR
    participant DD as deploy-env (dev)
    participant Rev as Prod reviewers
    participant DP as deploy-env (prod)
    participant EKS as EKS (healthai ns)

    Dev->>GH: PR
    GH->>CI: run CI (tests, lint, tf validate, kubeconform, docker build)
    CI-->>GH: checks green
    Dev->>GH: merge to main
    GH->>CD: push main (sha)
    CD->>STS: AssumeRoleWithWebIdentity (sub=ref:refs/heads/main)
    STS-->>CD: temp creds
    CD->>ECR: describe-images sha? (skip if exists)
    CD->>CD: build -> Trivy SARIF -> Trivy CRITICAL gate
    CD->>ECR: push healthai/<svc>:<sha> x3
    CD->>DD: workflow_call(environment=dev, image_tag=sha)
    DD->>STS: AssumeRole (sub=environment:dev)
    DD->>EKS: render, dry-run=server, apply -k overlays/dev
    DD->>EKS: rollout status x3
    alt rollout fails
        DD->>EKS: rollout undo x3
    end
    DD->>EKS: in-cluster smoke test
    Note over GH,DP: deploy-prod only for tags v* or manual dispatch
    Dev->>GH: git tag v1.4.0 && push
    GH->>CD: push tag (same sha -> images already exist, build skipped)
    CD->>DD: deploy dev again
    CD->>DP: request prod deployment
    DP-->>Rev: environment "prod" requires approval
    Rev->>DP: approve
    DP->>STS: AssumeRole (sub=environment:prod)
    DP->>EKS: render, dry-run, apply overlays/prod, rollout, smoke
```

### 8.6 Rollback options

| Situation | Action |
|---|---|
| Rollout fails in CD | Automatic `kubectl rollout undo` (previous ReplicaSet) |
| Bad release discovered later | Re-run CD for the last good tag (`workflow_dispatch` on the tag, or re-push the tag) — images are immutable and already in ECR, so build is skipped |
| Quick manual revert | `kubectl -n healthai rollout undo deployment/backend-java --to-revision=<n>` (`revisionHistoryLimit: 5`) |
| DB migration problem | Flyway is forward-only: ship a new migration; for disasters restore RDS to a point in time (§12) |
| Infra regression | `git revert` the Terraform change → plan/apply |

> `rollout undo` reverts Deployments but **not** ConfigMap/Secret/Ingress changes. Because the ConfigMap name is
> hash-suffixed, the previous ReplicaSet still references the previous ConfigMap (kustomize doesn't prune old
> ones), so config rolls back together with pods.

---

## 9. Observability

### 9.1 What exists

| Signal | Source | Destination |
|---|---|---|
| Control-plane logs | EKS (`api`, `audit`, `authenticator`, `controllerManager`, `scheduler`) | CloudWatch `/aws/eks/<cluster>/cluster` |
| Container logs | stdout/stderr of all pods → Fluent Bit (`amazon-cloudwatch-observability` add-on) | `/aws/containerinsights/<cluster>/application` |
| Node/pod metrics | CloudWatch agent (Container Insights) | `ContainerInsights` namespace |
| RDS metrics & logs | RDS + Enhanced Monitoring + Performance Insights; `postgresql`/`upgrade` log exports (slow queries > 1 s, connections) | CloudWatch |
| VPC flow logs | VPC module | CloudWatch log group (30 days) |
| App metrics | Spring Boot Actuator `/actuator/prometheus` (Micrometer, `http.server.requests` histograms) | Scrape-ready (annotations) — **no Prometheus is installed by this repo** |
| Alarms | 4 RDS alarms | SNS topic → email |
| Dashboard | `<name>-platform` | CloudWatch |

Application log formats: Java pattern `%5p [healthai-backend,<traceId>,<userId>]` (userId from MDC set by
`JwtAuthenticationFilter`); Python structured logs with a `request_id` (propagated via `X-Request-Id`) and
per-request `method/path/status/duration_ms`.

### 9.2 Useful Logs Insights queries

```sql
-- Errors by container in the last hour
SOURCE '/aws/containerinsights/healthai-prod/application'
| filter log like /ERROR/
| stats count(*) by kubernetes.container_name
| sort count(*) desc

-- Slow AI-service requests
SOURCE '/aws/containerinsights/healthai-prod/application'
| filter kubernetes.container_name = 'backend-ai' and log like /"duration_ms"/
| parse log '"duration_ms": *,' as ms
| filter ms > 5000
| sort @timestamp desc | limit 50

-- Refresh-token reuse (possible token theft) - Java logs a WARN
SOURCE '/aws/containerinsights/healthai-prod/application'
| filter log like /Refresh token reuse detected/
```

### 9.3 Adding Prometheus

Option A — **Amazon Managed Service for Prometheus** + ADOT collector or Managed Collector; option B —
`kube-prometheus-stack` Helm chart in a namespace labelled `kubernetes.io/metadata.name: monitoring`
(the `backend-java-ingress` NetworkPolicy already allows that namespace). With the Prometheus Operator, add a
`ServiceMonitor`/`PodMonitor` for `backend-java` path `/actuator/prometheus` (annotation-based discovery needs
explicit scrape config). Suggested SLO alerts:

```promql
# 5xx ratio > 2% over 5m
sum(rate(http_server_requests_seconds_count{status=~"5.."}[5m]))
  / sum(rate(http_server_requests_seconds_count[5m])) > 0.02

# p95 latency of the chat endpoint > 10s
histogram_quantile(0.95, sum by (le) (rate(http_server_requests_seconds_bucket{uri="/api/v1/chat/sessions/{id}/messages"}[5m]))) > 10
```

### 9.4 Suggested CloudWatch additions

* ALB `HTTPCode_Target_5XX_Count`, `TargetResponseTime` p95 alarms.
* Bedrock `InvocationThrottles`, `InvocationLatency`, `InputTokenCount`/`OutputTokenCount` (namespace
  `AWS/Bedrock`) for cost/throttling visibility.
* Metric filter on "Refresh token reuse detected" → security alarm.
* Container Insights `pod_number_of_container_restarts` alarm per Deployment.

---

## 10. Security

| Control | Implementation |
|---|---|
| **No static AWS keys** | Pods use IRSA (per-SA roles, `sub` + `aud` conditions); CI uses GitHub OIDC |
| **Least privilege IAM** | backend-ai: only 2 Bedrock model ARNs + one bucket + one KMS key; backend-java: bucket + named secrets; ESO: read named secrets; CI: 3 ECR repos + `DescribeCluster` |
| **IMDS hardening** | IMDSv2 required, hop limit 1 → pods can't steal the node role |
| **Encryption at rest** | KMS CMKs (rotation on) for RDS (storage, PI, master secret), S3 (default SSE-KMS + bucket key), Secrets Manager; EKS secrets envelope encryption; encrypted EBS (nodes + gp3 StorageClass); ECR KMS; SNS `alias/aws/sns` |
| **Encryption in transit** | ALB TLS policy `ELBSecurityPolicy-TLS13-1-2-2021-06` + HTTP→HTTPS redirect; RDS `rds.force_ssl=1` + JDBC `sslmode=require`; S3 bucket policy denies non-TLS and TLS < 1.2; AWS API calls over HTTPS |
| **Network isolation** | Private subnets for nodes; isolated DB subnets; RDS SG allows only the node SG; default-deny NetworkPolicies with explicit allows; `backend-ai` unreachable except from `backend-java`; EKS public endpoint CIDR-restricted in prod |
| **Pod hardening** | non-root, read-only root FS, drop ALL capabilities, no privilege escalation, seccomp RuntimeDefault, PSA `restricted` warn/audit, no SA token on frontend |
| **Secrets** | Generated in Terraform / by RDS, stored in Secrets Manager, synced by ESO; dev placeholders only in the dev overlay; base Secret is a template |
| **Supply chain** | Immutable ECR tags, scan-on-push, Trivy gate, CodeQL, Checkov, Dependabot, OCI provenance labels |
| **Auditability** | EKS audit logs, VPC flow logs, RDS connection logs, app `audit_logs` table, 365-day audit log group, `DataClass=PHI` tags, rendered manifests artifact per deploy |
| **App-level** | JWT HS256 (key ≥ 256 bits) with refresh rotation/reuse detection, BCrypt(10), internal API key (constant-time compare in Python), user-scoped FAISS indexes, emergency guard + disclaimer in AI replies |

Hardening backlog (not in code yet): WAFv2 on the ALB; restrict `0.0.0.0/0:443` egress with VPC interface
endpoints (Bedrock runtime, STS, Secrets Manager, ECR) + an egress firewall; Kyverno/Gatekeeper policies;
image signing (cosign) + admission verification; GuardDuty EKS protection; Security Hub; AWS Config
conformance pack for HIPAA; a BAA with AWS before storing real PHI; Bedrock guardrails.

---

## 11. Cost estimates and optimization

### 11.1 Approximate monthly cost (730 h, us-east-1 list prices, excluding tax/free tier)

| Component | Dev (`dev.tfvars`) | Prod (`prod.tfvars`) |
|---|---|---|
| EKS control plane ($0.10/h) | ~$73 | ~$73 |
| Worker nodes | 2 × t3.large **Spot** (~$0.025–0.035/h) ≈ $35–50 | 3 × m6i.xlarge on-demand (~$0.192/h) ≈ $420 (up to 9 nodes ≈ $1,260) |
| NAT gateway ($0.045/h + $0.045/GB) | 1 × ≈ $33 + data | 3 × ≈ $99 + data |
| ALB ($0.0225/h + LCU) | ≈ $17–25 | ≈ $20–50 |
| RDS PostgreSQL | db.t4g.small single-AZ ≈ $24 + 20 GiB gp3 ≈ $2.5 | db.r6g.large Multi-AZ ≈ $330 + 100 GiB gp3 Multi-AZ ≈ $25 + PI/backups |
| EBS (node roots 50 GiB each + PVCs) | ≈ $10 | ≈ $20 |
| S3 + KMS (3 CMKs × $1) + Secrets Manager (3 × $0.40) | ≈ $5 | ≈ $10–20 |
| CloudWatch (Container Insights metrics, log ingestion $0.50/GB, flow logs) | ≈ $20–50 | ≈ $100–300 |
| **Infrastructure subtotal** | **≈ $220–280** | **≈ $1,100–1,400** at minimum scale |
| Bedrock (usage-based) | mock provider in dev overlay → $0 | see below |

Bedrock example (Claude 3 Sonnet ≈ $3 per 1M input tokens, $15 per 1M output tokens; Titan Embeddings V2 ≈
$0.02 per 1M tokens): 10,000 chat turns/month × (2,000 input + 400 output tokens) ≈ 20M in + 4M out ≈
$60 + $60 = **≈ $120/month**; embedding 5,000 report pages (~1M tokens) ≈ **$0.02**. Routing + agent calls can
mean 2 LLM calls per turn — measure with Bedrock CloudWatch token metrics.

### 11.2 Optimization levers

| Lever | Where | Saving |
|---|---|---|
| Spot nodes for stateless pods | `node_capacity_type = "SPOT"` (dev already) / a second Spot node group in prod | 60–70 % on compute |
| Graviton (arm64) nodes + multi-arch images | node AMI `AL2023_ARM_64_STANDARD`, `docker buildx --platform linux/amd64,linux/arm64` | ~20 % |
| Karpenter / Cluster Autoscaler | not installed — nodes don't scale with HPA today | right-sizing |
| Single NAT in non-prod; VPC interface endpoints for ECR/STS/Bedrock | vpc module | NAT data charges |
| Scale dev to zero overnight | `kubectl scale`, node group desired 0, RDS stop (7-day max) | 50 %+ in dev |
| Drop dev RDS if unused | dev overlay uses in-cluster Postgres | ~$27 |
| Cheaper model for routing | e.g. Claude 3 Haiku for `IntentRouter`, Sonnet for answers | large Bedrock savings |
| Prompt/context trimming | `RAG_TOP_K=4`, `CHUNK_SIZE=1000`, history window | tokens |
| Log retention + filtering | `log_retention_days`, DEBUG only in dev | CloudWatch |
| S3 lifecycle (`reports/`, `faiss-index/`, §4.4) | IA/Glacier IR tiers, noncurrent-version expiry | storage |
| Savings Plans / RDS RIs | prod steady state | 30–60 % |

---

## 12. Disaster recovery and backup

| Data | Mechanism in code | RPO / notes |
|---|---|---|
| PostgreSQL (RDS) | Automated backups (3 d dev / 30 d prod), PITR, Multi-AZ synchronous standby (prod), `delete_automated_backups = false`, final snapshot when deletion protection is on, `copy_tags_to_snapshot` | PITR ≈ 5 min RPO; Multi-AZ failover ~1–2 min RTO |
| Report files (S3) | Versioning (noncurrent versions under `reports/` kept 90 d), SSE-KMS (CMK) | Recover deletes/overwrites |
| FAISS indexes | EBS PVC (`reclaimPolicy: Retain`) + per-user **S3 snapshots** after every write (`faiss-index/<user>/`) when `S3_BUCKET` is set (prod); on load, a missing local index is downloaded from S3; corrupted index is rebuilt from stored chunk text | Re-derivable from reports by re-ingesting |
| Secrets | Secrets Manager recovery window (30 d prod) | |
| Container images | Immutable ECR tags, last 50 kept | Redeploy any recent SHA |
| Infrastructure | Terraform code + versioned remote state | Rebuild region with `apply` |
| Kubernetes desired state | Git + rendered manifest artifacts | Re-apply |

Restore drills:

```bash
# Point-in-time restore into a new instance
aws rds restore-db-instance-to-point-in-time \
  --source-db-instance-identifier healthai-prod \
  --target-db-instance-identifier healthai-prod-restore \
  --restore-time 2026-12-05T10:00:00Z --db-subnet-group-name <subnet-group> \
  --vpc-security-group-ids <rds-sg>
# then update DB_URL (RDS_ENDPOINT) and redeploy, or rename instances

# Restore a deleted S3 object version
aws s3api list-object-versions --bucket <bucket> --prefix reports/<userId>/
aws s3api copy-object --bucket <bucket> --key <key> \
  --copy-source "<bucket>/<key>?versionId=<id>"
```

Not implemented (multi-region DR exercises): RDS cross-region automated backup replication or a read replica,
S3 Cross-Region Replication (with a replica KMS key), ECR replication, a pilot-light second cluster from the
same Terraform with a different `aws_region`, Route 53 failover records.

---

## 13. Teardown

Order matters — the ALB and EBS volumes are created by Kubernetes controllers, not Terraform; destroy them
first or `terraform destroy` will hang on VPC dependencies.

```bash
# 1. Remove the app (deletes Ingress -> ALB, Services, PVC objects)
kubectl delete -k .deploy-build/k8s/overlays/dev      # or overlays/prod
kubectl -n healthai get ingress                        # wait until gone (ALB deleted)

# 2. Retained EBS volumes (StorageClass reclaimPolicy: Retain)
kubectl get pv                                         # Released PVs
kubectl delete pv <pv-name>
aws ec2 describe-volumes --filters Name=tag:kubernetes.io/created-for/pvc/namespace,Values=healthai \
  --query 'Volumes[].VolumeId'                         # delete with aws ec2 delete-volume after backup

# 3. Helm add-ons
helm uninstall external-secrets -n external-secrets
helm uninstall metrics-server -n kube-system
helm uninstall aws-load-balancer-controller -n kube-system

# 4. Empty versioned S3 bucket and ECR repos (force_destroy/force_delete are false)
aws s3api delete-objects ...   # or: aws s3 rm s3://<bucket> --recursive  + delete all versions/markers
aws ecr batch-delete-image --repository-name healthai/frontend --image-ids "$(aws ecr list-images --repository-name healthai/frontend --query 'imageIds' --output json)"

# 5. Prod only: disable deletion protection first
#    set db_deletion_protection = false in prod.tfvars, terraform apply

# 6. Destroy
cd deploy/terraform && terraform destroy -var-file=envs/dev.tfvars
```

Side effects to expect: KMS keys enter a 30-day *pending deletion* window; Secrets Manager secrets enter their
recovery window (0 days in dev = immediate); a final RDS snapshot `healthai-<env>-final` remains when deletion
protection was on (delete manually if not needed); retained automated backups expire per retention;
CloudWatch log groups created by AWS services (Container Insights, RDS) may remain — delete to stop storage
charges.

---

## 14. Troubleshooting

| Symptom | Likely cause | Fix / command |
|---|---|---|
| `terraform apply` fails creating OIDC provider: `EntityAlreadyExists` | GitHub OIDC provider already exists in the account | `create_github_oidc_provider = false` |
| ECR `RepositoryAlreadyExistsException` in second env | Shared account | `create_ecr_repositories = false` |
| `kubectl` → `You must be logged in to the server (Unauthorized)` | Your IAM principal has no EKS access entry | Use the Terraform-creator identity or add `aws_eks_access_entry` |
| Ingress has no ADDRESS | LB Controller missing/crashing, subnet tags, invalid cert ARN | `kubectl -n kube-system logs deploy/aws-load-balancer-controller`; `kubectl describe ingress healthai -n healthai` |
| ALB 502/503 on `/api` | backend-java not Ready, NetworkPolicy blocks ALB CIDR, health-check path | `kubectl get endpoints backend-java -n healthai`; check readiness logs |
| `CreateContainerConfigError: secret "healthai-secrets" not found` (prod) | ESO not installed / SecretStore not Ready / IRSA ARN wrong | `kubectl -n healthai describe externalsecret healthai-secrets`; check ESO SA annotation |
| `ExternalSecret` error `AccessDeniedException ... kms:Decrypt` | Key not in `secret_kms_key_arns` | Verify IAM module inputs |
| backend-java `CrashLoopBackOff`, Flyway / connection refused | `RDS_ENDPOINT` placeholder not rendered, SG, SSL | `kubectl get cm -n healthai -o yaml \| grep DB_URL`; `psql "host=... sslmode=require"` from a debug pod labelled `app=backend-java` |
| backend-java `IllegalStateException: JWT_SECRET must be ... 256 bits` | Bad secret value | Check `healthai/<env>/jwt-secret` is base64 of ≥ 32 bytes |
| AI replies are the Java fallback ("temporarily unavailable") | backend-ai down, wrong `INTERNAL_API_KEY`, NetworkPolicy | `kubectl logs deploy/backend-ai`; keys must match in both pods |
| backend-ai `AccessDeniedException` from Bedrock | Model access not enabled, wrong region, model id not in IAM policy | §6.2; compare ConfigMap model ids with Terraform vars |
| Bedrock `ThrottlingException` | Account quotas | Request quota increase; retries are adaptive in `ChatBedrockConverse` config |
| backend-ai pod `Pending`: `volume node affinity conflict` / `didn't match pod affinity` | RWO EBS volume in another AZ / co-location rule | Replicas must fit on the node with the volume; consider EFS |
| PVC `Pending` | EBS CSI add-on missing / `WaitForFirstConsumer` (normal until pod scheduled) | `kubectl -n kube-system get pods \| grep ebs` |
| HPA `TARGETS <unknown>` | metrics-server missing/not Ready (it is installed by `deploy-aws.sh`) | `kubectl -n kube-system get deploy metrics-server`; `kubectl top pods -n healthai`; reinstall via §6.5 |
| Pods can't resolve DNS | Missing DNS egress policy in a custom namespace | `allow-dns-egress` must be applied |
| `ImagePullBackOff` | Wrong `ACCOUNT_ID`/tag, node role lacks ECR read, arm64 image on x86 nodes | `kubectl describe pod`; build with `--platform linux/amd64` |
| CD `Not authorized to perform sts:AssumeRoleWithWebIdentity` | `sub` mismatch (branch, environment name), wrong org/repo in tfvars | Compare token `sub` with the trust policy |
| CD `--dry-run=server` fails: `no matches for kind "ExternalSecret"` | ESO CRDs not installed | §6.5 |
| CORS errors in browser | `CORS_ALLOWED_ORIGINS` doesn't include the site origin | Update overlay ConfigMap / `APP_HOST` render |
| Upload fails with 413 | ALB OK, nginx `client_max_body_size 12m`, Spring 10 MB | File > 10 MB is rejected by design |
| `terraform destroy` hangs on subnets/VPC | Leftover ALB/ENIs/EBS | §13 steps 1–2 |

Debug pod that NetworkPolicies allow to reach backend-java:

```bash
kubectl -n healthai run dbg --rm -it --image=curlimages/curl:8.10.1 --labels=app=frontend -- sh
```

---

## 15. Known gaps found while documenting

| # | Gap | Impact | Suggested fix |
|---|---|---|---|
| 1 | Dev Terraform creates RDS/S3 that dev overlay doesn't use | Idle cost | Make RDS optional or use it in dev |
| 2 | No cluster autoscaler / Karpenter / Prometheus installed (metrics-server **is** installed by `deploy-aws.sh`) | HPAs scale pods, but nodes don't scale; no metrics backend for app dashboards | Add Karpenter (or Cluster Autoscaler) and `kube-prometheus-stack` to `deploy-aws.sh` or EKS add-ons |
| 3 | Secret rotation doesn't restart pods | Stale DB password after RDS rotation | Reloader or file-mounted secrets |
| 4 | `backend.tf` commented while `deploy-aws.sh` passes `-backend-config` | Remote state silently not used | Add `backend "s3" {}` |
| 5 | Smoke-test pod labelled `app=frontend` is briefly selected by the `frontend` Service/PDB | Possible stray requests during the ~seconds it runs | Use a dedicated label + NetworkPolicy for smoke tests |
| 6 | CSP `connect-src` contains `http://localhost:8080` in prod image | Slightly broader than needed | Environment-specific header file |

Fixed since the first draft of this guide (kept here for reference): S3 lifecycle filters now match the real
keys (`reports/<userId>/…`, `faiss-index/<user_key>/…`); report objects use the bucket's SSE-KMS CMK (no
explicit per-object encryption on `PutObject`); prod runs `SPRING_PROFILES_ACTIVE=docker,aws` so `application-aws.yml` is
active and Flyway loads schema migrations only; `deploy-aws.sh` installs metrics-server for the HPAs.

---

## 16. Study notes

* **IRSA in one sentence:** the EKS OIDC issuer signs a projected SA token; STS trusts that issuer and maps
  `system:serviceaccount:<ns>:<sa>` to an IAM role via the trust policy's `sub`/`aud` conditions.
* **GitHub OIDC** is the same pattern with GitHub's issuer; `sub` encodes repo + ref/environment.
* **EKS Access Entries** replace the `aws-auth` ConfigMap for mapping IAM principals to Kubernetes permissions.
* **Kustomize vocabulary:** base, overlay, component (`kind: Component` — reusable optional feature),
  `configMapGenerator` (hash suffix → rollout), `images` transformer, strategic-merge vs JSON6902 patches,
  `$patch: delete`.
* **ALB `target-type: ip`** sends traffic straight to pod IPs (needs VPC CNI); NetworkPolicies must allow the ALB
  source CIDR.
* **Probes:** startup (slow boot) → liveness (restart if hung) → readiness (receive traffic). `preStop sleep`
  avoids 502s during rolling updates.
* **RWO EBS + multiple replicas** forces co-location; RWX (EFS) or shared object storage enables scale-out.
  Co-located replicas share the FAISS files safely thanks to per-user `flock` writes + mtime-based reloads.
* **Immutable tags + SHA** make rollbacks deterministic and deployments auditable.
* **Defense in depth:** SG (L4, AWS) + NetworkPolicy (L3/4, pod) + IAM (API) + KMS (data) + app auth (JWT).
* **RDS-managed master password** keeps credentials out of Terraform state and rotates automatically.

---

## 17. Interview Q&A

1. **How do pods get AWS credentials without access keys?** IRSA: the SA annotation makes the pod identity
   webhook inject a web-identity token + role ARN; the SDK calls `AssumeRoleWithWebIdentity`. Trust policy
   restricts `sub` to `system:serviceaccount:healthai:backend-ai` and `aud` to `sts.amazonaws.com`.
2. **Why IMDSv2 with hop limit 1?** Containers are one extra network hop away, so they can't reach IMDS and
   can't fall back to the more privileged node role.
3. **How does CI authenticate to AWS?** GitHub OIDC → `AssumeRoleWithWebIdentity` with trust conditions on repo,
   branch `main`, tags `v*` or GitHub environments; credentials last ≤ 1 h.
4. **How does CI get Kubernetes permissions?** An EKS access entry for the GitHub role with
   `AmazonEKSClusterAdminPolicy` (could be narrowed to namespace edit if cluster-scoped objects were pre-created).
5. **Why three subnet tiers?** Public for ALB/NAT; private for nodes/pods (outbound via NAT); isolated
   database subnets with no internet route for RDS.
6. **Why /20 private subnets?** VPC CNI assigns a VPC IP per pod; small subnets exhaust IPs quickly.
7. **How are secrets delivered to pods?** Terraform/RDS → Secrets Manager → ESO (IRSA) → k8s Secret → env vars.
   Nothing secret is committed; base Secret is a template deleted by the prod component.
8. **What happens when the RDS password rotates?** ESO updates the Secret within `refreshInterval` (1 h); pods
   need a restart to pick up env vars — a known gap.
9. **How do you guarantee zero-downtime deploys?** `maxUnavailable: 0`, readiness probes, PDBs, topology spread,
   `preStop` sleep + graceful shutdown, ALB health checks on readiness.
10. **How do rollbacks work?** Automatic `rollout undo` on failed rollouts; redeploy older immutable SHA tags;
    Flyway migrations are forward-only.
11. **Why `configMapGenerator` instead of a plain ConfigMap?** Hash suffix changes on content change → pods roll
    automatically and old ReplicaSets keep their config.
12. **Why a Kustomize component for External Secrets?** It's an optional, reusable feature that adds resources
    and deletes the template Secret — included by prod, not dev.
13. **Why is `backend-ai` single-node?** FAISS index on a ReadWriteOnce EBS volume; pod affinity co-locates
    replicas. Several replicas (and uvicorn workers) on that node share the volume safely: writes take a
    per-user `flock` and re-read the latest store, readers reload when `store.json` changes. Chat memory is not
    pinned to a pod because Java sends the history with every request. Scale-out alternatives: EFS,
    per-replica S3 snapshot hydration, or a managed vector DB
    (OpenSearch Serverless, Aurora pgvector).
14. **How is Bedrock access limited?** IAM allows `InvokeModel*` only on two foundation-model ARNs, only for the
    `backend-ai` SA; plus account-level model access enablement.
15. **What encryption is used?** KMS CMKs with rotation for RDS/S3/Secrets, EBS encryption, ECR KMS, TLS 1.2+
    everywhere (ALB policy, `rds.force_ssl`, S3 deny-non-TLS policy).
16. **What do the NetworkPolicies achieve?** Default deny; only ALB→frontend/java, frontend→java, java→ai/RDS/443,
    ai→443, DNS. A compromised frontend can't reach the AI service or the DB.
17. **How would you reduce NAT cost?** Gateway endpoint for S3 (exists) + interface endpoints for ECR API/DKR,
    STS, Secrets Manager, Bedrock runtime, CloudWatch Logs.
18. **How is the supply chain protected?** Trivy SARIF + CRITICAL gate before push, immutable tags, ECR scan on
    push, CodeQL, Checkov, Dependabot.
19. **What's the DR posture?** Multi-AZ RDS + PITR, S3 versioning, retained EBS + S3 FAISS snapshots,
    IaC rebuild. Single-region — cross-region replication would be the next step.
20. **Why `WaitForFirstConsumer`?** EBS volumes are AZ-bound; binding waits until the pod is scheduled so the
    volume is created in the same AZ.

---

## 18. Exercises

1. **Deploy dev end-to-end** in a sandbox account with `deploy-aws.sh dev`; record every Terraform output and
   map it to the GitHub variables table (§6.13).
2. **Verify the S3 lifecycle rules** — upload a report, then confirm with
   `aws s3api get-bucket-lifecycle-configuration` and `aws s3 ls s3://<bucket>/reports/` that the object key
   (`reports/<userId>/<uuid>-<file>`) and FAISS snapshots (`faiss-index/<user_key>/`) fall under the rule filters.
3. **Verify the CMK is used for reports** with `aws s3api head-object` (`ServerSideEncryption: aws:kms`,
   `SSEKMSKeyId` = the bucket CMK).
4. **Install Karpenter** (metrics-server is already installed), then load-test chat and watch HPA + node scaling.
5. **Add Reloader** so pods restart when `healthai-secrets` changes; simulate by rotating
   `healthai/dev/internal-api-key`.
6. **Interface endpoints:** add Bedrock runtime, STS, ECR, Secrets Manager and Logs endpoints to the VPC module,
   then tighten the `0.0.0.0/0:443` egress NetworkPolicies to the VPC CIDR.
7. **WAF:** create a WAFv2 web ACL with AWS managed rule groups and attach it via the Ingress annotation.
8. **Prometheus:** install `kube-prometheus-stack` in `monitoring`, add a `ServiceMonitor` for backend-java and
   the two PromQL alerts from §9.3.
9. **Bedrock observability:** add CloudWatch alarms on `AWS/Bedrock` `InvocationThrottles` and a dashboard
   widget for token counts per model.
10. **Multi-region DR plan:** enable RDS cross-region backup replication and S3 CRR in Terraform; write the
    runbook for failing over to `us-west-2`.
11. **Least-privilege CI:** pre-create the Namespace and StorageClass, then replace the cluster-admin policy
    with `AmazonEKSEditPolicy` scoped to `healthai`.
12. **Cost drill:** use the Pricing Calculator to price your dev deployment, then implement two optimizations
    from §11.2 and estimate the savings.
