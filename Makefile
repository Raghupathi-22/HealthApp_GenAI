# HealthAI Platform - developer shortcuts. Run `make help`.
# Windows: use Git Bash / WSL, or the scripts/*.ps1 equivalents.

SHELL         := /bin/bash
.DEFAULT_GOAL := help

COMPOSE       ?= docker compose
ENV           ?= dev
TF_DIR        := deploy/terraform
K8S_DIR       := deploy/k8s
IMAGE_TAG     ?= $(shell git rev-parse --short=12 HEAD 2>/dev/null || echo local)

.PHONY: help env up up-tools up-bedrock down clean logs ps restart smoke \
        test test-java test-ai test-frontend lint lint-ai lint-frontend build-images \
        tf-init tf-fmt tf-validate tf-plan tf-apply k8s-build k8s-validate deploy-aws psql

help: ## Show this help
	@grep -hE '^[a-zA-Z_-]+:.*?## ' $(MAKEFILE_LIST) | awk 'BEGIN {FS = ":.*?## "}; {printf "  \033[36m%-16s\033[0m %s\n", $$1, $$2}'

# ----------------------------------------------------------------- Local stack
env: ## Create .env from .env.example if missing
	@if [ ! -f .env ] && [ -f .env.example ]; then cp .env.example .env && echo "created .env"; fi

up: env ## Build & start the full stack (postgres, backend-ai, backend-java, frontend)
	$(COMPOSE) up -d --build

up-tools: env ## Start the stack + pgAdmin (http://localhost:5050)
	$(COMPOSE) --profile tools up -d --build

up-bedrock: env ## Start the stack with AWS Bedrock as AI provider
	@[ -f docker-compose.override.yml ] || cp docker-compose.override.example.yml docker-compose.override.yml
	$(COMPOSE) up -d --build

down: ## Stop containers
	$(COMPOSE) --profile tools down

clean: ## Stop containers and DELETE volumes (database, FAISS index)
	$(COMPOSE) --profile tools down -v --remove-orphans

logs: ## Tail logs (SERVICE=backend-java to filter)
	$(COMPOSE) logs -f --tail=200 $(SERVICE)

ps: ## Show container status
	$(COMPOSE) ps

restart: ## Restart a service (SERVICE=backend-ai)
	$(COMPOSE) restart $(SERVICE)

psql: ## Open psql in the postgres container
	$(COMPOSE) exec postgres psql -U healthai -d healthai

smoke: ## Smoke test the running stack (health + demo login)
	./scripts/smoke-test.sh

# ----------------------------------------------------------------- Tests / lint
test: test-java test-ai test-frontend ## Run all unit tests

test-java: ## Backend Java tests (mvn verify)
	cd backend-java && if [ -x ./mvnw ]; then ./mvnw -B -ntp verify; else mvn -B -ntp verify; fi

test-ai: ## AI service tests (mock provider)
	cd backend-ai && AI_PROVIDER=mock python -m pytest -q

test-frontend: ## Frontend tests (vitest)
	cd frontend && CI=true npm test

lint: lint-ai lint-frontend tf-fmt ## Run linters

lint-ai:
	cd backend-ai && ruff check .

lint-frontend:
	cd frontend && npm run lint --if-present

build-images: ## Build all Docker images via compose
	$(COMPOSE) build

# ----------------------------------------------------------------- Infrastructure
tf-init: ## terraform init (no remote backend)
	terraform -chdir=$(TF_DIR) init -backend=false

tf-fmt: ## terraform fmt check
	terraform -chdir=$(TF_DIR) fmt -check -recursive

tf-validate: tf-init ## terraform validate
	terraform -chdir=$(TF_DIR) validate

tf-plan: ## terraform plan (ENV=dev|prod)
	terraform -chdir=$(TF_DIR) init -input=false
	terraform -chdir=$(TF_DIR) plan -var-file=envs/$(ENV).tfvars -out=tfplan

tf-apply: ## terraform apply the saved plan
	terraform -chdir=$(TF_DIR) apply tfplan

k8s-build: ## Render kustomize overlay (ENV=dev|prod)
	kubectl kustomize $(K8S_DIR)/overlays/$(ENV)

k8s-validate: ## Validate all overlays with kubeconform
	@for o in $(K8S_DIR)/overlays/*/; do echo "== $$o"; kubectl kustomize $$o | kubeconform -strict -summary -ignore-missing-schemas -; done

deploy-aws: ## Full AWS deploy: terraform + images + kubectl (ENV=dev|prod)
	./scripts/deploy-aws.sh $(ENV)
