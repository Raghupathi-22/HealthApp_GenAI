#!/usr/bin/env bash
# HealthAI Platform - one-shot AWS deployment (infra + images + Kubernetes).
#
#   ./scripts/deploy-aws.sh dev
#   ./scripts/deploy-aws.sh prod --skip-terraform
#
# Steps: terraform apply -> ECR build/push (tag = git SHA) -> EKS kubeconfig ->
#        Helm: AWS Load Balancer Controller + External Secrets Operator ->
#        render & kubectl apply -k deploy/k8s/overlays/<env> -> rollout status.
#
# Optional env:
#   TF_STATE_BUCKET / TF_LOCK_TABLE  enable the S3 backend (see deploy/terraform/backend.tf)
#   ACM_CERT_ARN                     ACM certificate for the ALB HTTPS listener (required for HTTPS)
#   APP_HOST                         public hostname (e.g. dev.healthai.example.com)
#   AUTO_APPROVE=true                pass -auto-approve to terraform apply
set -euo pipefail

ENV_NAME="${1:-}"
shift || true
[[ "$ENV_NAME" =~ ^(dev|prod)$ ]] || { echo "usage: $0 <dev|prod> [--skip-terraform] [--skip-build]" >&2; exit 1; }

SKIP_TF=false; SKIP_BUILD=false
for arg in "$@"; do
  case "$arg" in
    --skip-terraform) SKIP_TF=true ;;
    --skip-build) SKIP_BUILD=true ;;
    *) echo "Unknown option: $arg" >&2; exit 1 ;;
  esac
done

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
TF_DIR="$ROOT/deploy/terraform"
BUILD_DIR="$ROOT/.deploy-build"
NAMESPACE=healthai

log() { printf '\n\033[1;34m==> %s\033[0m\n' "$*"; }

log "Checking prerequisites"
for tool in aws terraform docker kubectl kustomize helm git; do
  command -v "$tool" >/dev/null 2>&1 || { echo "missing required tool: $tool" >&2; exit 1; }
done
aws sts get-caller-identity --output text --query Account >/dev/null || { echo "AWS credentials not configured" >&2; exit 1; }

IMAGE_TAG="$(git -C "$ROOT" rev-parse --short=12 HEAD 2>/dev/null || date +%Y%m%d%H%M%S)"
if [ -n "$(git -C "$ROOT" status --porcelain 2>/dev/null || true)" ]; then
  IMAGE_TAG="${IMAGE_TAG}-dirty-$(date +%s)" # immutable ECR tags: never reuse a tag for different content
fi

# ---------------------------------------------------------------- Terraform
cd "$TF_DIR"
if [ -n "${TF_STATE_BUCKET:-}" ]; then
  terraform init -input=false -reconfigure \
    -backend-config="bucket=${TF_STATE_BUCKET}" \
    -backend-config="key=healthai/${ENV_NAME}/terraform.tfstate" \
    -backend-config="dynamodb_table=${TF_LOCK_TABLE:-healthai-tf-locks}" \
    -backend-config="encrypt=true"
else
  terraform init -input=false
fi

if ! $SKIP_TF; then
  log "terraform apply (${ENV_NAME})"
  APPROVE=(); [ "${AUTO_APPROVE:-false}" = "true" ] && APPROVE=(-auto-approve)
  terraform apply -input=false -var-file="envs/${ENV_NAME}.tfvars" ${APPROVE[@]+"${APPROVE[@]}"}
fi

tf_out() { terraform output -raw "$1"; }
export AWS_REGION="$(tf_out aws_region)"
export ACCOUNT_ID="$(tf_out account_id)"
export ECR_REGISTRY="$(tf_out ecr_registry)"
export RDS_ENDPOINT="$(tf_out rds_endpoint)"
export RDS_MASTER_SECRET_ARN="$(tf_out rds_master_secret_arn)"
export REPORTS_BUCKET="$(tf_out reports_bucket_name)"
CLUSTER_NAME="$(tf_out eks_cluster_name)"
LB_ROLE_ARN="$(tf_out irsa_load_balancer_controller_role_arn)"
VPC_ID="$(tf_out vpc_id)"
export IMAGE_TAG
cd "$ROOT"

# ---------------------------------------------------------------- Images
if ! $SKIP_BUILD; then
  log "Building & pushing images to ${ECR_REGISTRY} (tag ${IMAGE_TAG})"
  aws ecr get-login-password --region "$AWS_REGION" | docker login --username AWS --password-stdin "$ECR_REGISTRY"
  for svc in frontend backend-java backend-ai; do
    image="${ECR_REGISTRY}/healthai/${svc}:${IMAGE_TAG}"
    if aws ecr describe-images --region "$AWS_REGION" --repository-name "healthai/${svc}" --image-ids imageTag="$IMAGE_TAG" >/dev/null 2>&1; then
      echo "  ${image} already exists - skipping"
      continue
    fi
    docker build --platform linux/amd64 -t "$image" "$ROOT/$svc"
    docker push "$image"
  done
fi

# ---------------------------------------------------------------- Cluster add-ons
log "Configuring kubectl for ${CLUSTER_NAME}"
aws eks update-kubeconfig --region "$AWS_REGION" --name "$CLUSTER_NAME"

log "Installing/upgrading AWS Load Balancer Controller, External Secrets Operator and metrics-server (HPA metrics)"
helm repo add eks https://aws.github.io/eks-charts >/dev/null 2>&1 || true
helm repo add external-secrets https://charts.external-secrets.io >/dev/null 2>&1 || true
helm repo add metrics-server https://kubernetes-sigs.github.io/metrics-server/ >/dev/null 2>&1 || true
helm repo update >/dev/null
helm upgrade --install aws-load-balancer-controller eks/aws-load-balancer-controller \
  -n kube-system \
  --set clusterName="$CLUSTER_NAME" \
  --set region="$AWS_REGION" \
  --set vpcId="$VPC_ID" \
  --set serviceAccount.create=true \
  --set serviceAccount.name=aws-load-balancer-controller \
  --set "serviceAccount.annotations.eks\.amazonaws\.com/role-arn=${LB_ROLE_ARN}" \
  --wait
helm upgrade --install external-secrets external-secrets/external-secrets \
  -n external-secrets --create-namespace --set installCRDs=true --wait
# HorizontalPodAutoscalers in deploy/k8s need the resource metrics API.
helm upgrade --install metrics-server metrics-server/metrics-server -n kube-system --wait

# ---------------------------------------------------------------- Manifests
log "Rendering deploy/k8s/overlays/${ENV_NAME}"
rm -rf "$BUILD_DIR"; mkdir -p "$BUILD_DIR"
cp -R "$ROOT/deploy/k8s" "$BUILD_DIR/k8s"
bash "$ROOT/scripts/render-k8s.sh" "$ENV_NAME" "$BUILD_DIR/k8s"

log "kubectl apply -k (${ENV_NAME})"
kubectl apply -k "$BUILD_DIR/k8s/overlays/${ENV_NAME}"
for d in backend-ai backend-java frontend; do
  kubectl -n "$NAMESPACE" rollout status "deployment/$d" --timeout=10m
done

ALB="$(kubectl -n "$NAMESPACE" get ingress healthai -o jsonpath='{.status.loadBalancer.ingress[0].hostname}' 2>/dev/null || true)"
log "Done"
echo "  Image tag : ${IMAGE_TAG}"
echo "  ALB       : ${ALB:-<pending - check: kubectl -n $NAMESPACE get ingress>}"
echo "  Point DNS (${APP_HOST:-your host}) at the ALB, then run:"
echo "    FRONTEND_URL=https://${APP_HOST:-<host>} API_URL=https://${APP_HOST:-<host>} AI_URL= ./scripts/smoke-test.sh"
