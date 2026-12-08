#!/usr/bin/env bash
# Fills the placeholders in deploy/k8s (ACCOUNT_ID, RDS endpoint, cert ARN, hosts, image tags)
# for one environment, IN PLACE inside the given kustomize root copy.
#
# Usage: scripts/render-k8s.sh <env> <k8s-dir>
# Required env: ACCOUNT_ID, IMAGE_TAG
# Optional env: AWS_REGION (us-east-1), ECR_REGISTRY, ACM_CERT_ARN, APP_HOST,
#               RDS_ENDPOINT, RDS_MASTER_SECRET_ARN, REPORTS_BUCKET
set -euo pipefail

ENV_NAME="${1:?usage: render-k8s.sh <dev|prod> <k8s-dir>}"
K8S_DIR="${2:?usage: render-k8s.sh <dev|prod> <k8s-dir>}"
: "${ACCOUNT_ID:?ACCOUNT_ID is required}"
: "${IMAGE_TAG:?IMAGE_TAG is required}"
AWS_REGION="${AWS_REGION:-us-east-1}"
ECR_REGISTRY="${ECR_REGISTRY:-${ACCOUNT_ID}.dkr.ecr.${AWS_REGION}.amazonaws.com}"
OVERLAY="${K8S_DIR}/overlays/${ENV_NAME}"

[ -d "$OVERLAY" ] || { echo "overlay not found: $OVERLAY" >&2; exit 1; }

# Portable in-place sed (GNU + BSD)
subst() { # subst <from> <to>
  local from="$1" to="$2"
  [ -n "$to" ] || return 0
  find "$K8S_DIR" -name '*.yaml' -type f -print0 |
    xargs -0 sed -i.bak "s|${from}|${to}|g"
  find "$K8S_DIR" -name '*.yaml.bak' -type f -delete
}

[ -n "${ACM_CERT_ARN:-}" ] && subst "arn:aws:acm:us-east-1:ACCOUNT_ID:certificate/CERT_ID" "$ACM_CERT_ARN"
[ -n "${RDS_MASTER_SECRET_ARN:-}" ] && subst "RDS_MASTER_SECRET_ARN" "$RDS_MASTER_SECRET_ARN"
[ -n "${RDS_ENDPOINT:-}" ] && subst "RDS_ENDPOINT" "$RDS_ENDPOINT"
[ -n "${REPORTS_BUCKET:-}" ] && subst "healthai-${ENV_NAME}-reports-ACCOUNT_ID" "$REPORTS_BUCKET"
if [ -n "${APP_HOST:-}" ]; then
  if [ "$ENV_NAME" = "prod" ]; then
    subst "healthai.example.com" "$APP_HOST"
  else
    subst "${ENV_NAME}.healthai.example.com" "$APP_HOST"
  fi
fi
subst "us-east-1" "$AWS_REGION"
subst "ACCOUNT_ID" "$ACCOUNT_ID"

# Pin images to the immutable git-SHA tag pushed to ECR
(
  cd "$OVERLAY"
  for svc in frontend backend-java backend-ai; do
    kustomize edit set image "healthai-${svc}=${ECR_REGISTRY}/healthai/${svc}:${IMAGE_TAG}"
  done
)

echo "Rendered ${OVERLAY} (tag ${IMAGE_TAG})"
