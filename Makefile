# FinFlow Engine — developer shortcuts. Run `make help`.
SHELL := /bin/bash
COMPOSE := docker compose -f infra/docker-compose.yml --env-file .env
JAVA_HOME ?= $(shell /usr/libexec/java_home -v 21 2>/dev/null)
export JAVA_HOME
MVN := cd services && ./mvnw -B

.DEFAULT_GOAL := help
.PHONY: help env infra-up infra-down infra-reset infra-ps infra-logs build test run-payment run-core run-notification run-audit fe-install fe-dev fe-build fe-lint health

help: ## Show this help
	@grep -E '^[a-zA-Z_-]+:.*?## ' $(MAKEFILE_LIST) | awk 'BEGIN {FS = ":.*?## "}; {printf "  \033[36m%-18s\033[0m %s\n", $$1, $$2}'

env: ## Create .env from .env.example if missing
	@test -f .env || (cp .env.example .env && echo "Created .env")

infra-up: env ## Start all infrastructure containers
	$(COMPOSE) up -d
	@$(COMPOSE) ps

infra-down: ## Stop infrastructure (keep data)
	$(COMPOSE) down

infra-reset: ## Stop infrastructure AND delete all volumes (destroys data)
	$(COMPOSE) down -v

infra-ps: ## Container status
	$(COMPOSE) ps -a

infra-logs: ## Tail infrastructure logs
	$(COMPOSE) logs -f --tail=100

build: ## Build + unit + integration tests for all services (Docker required)
	$(MVN) verify

test: ## Unit tests only (fast)
	$(MVN) test

run-payment: ## Run payment-service on :8081
	$(MVN) -pl payment-service spring-boot:run
run-core: ## Run mock-core-esb on :8082
	$(MVN) -pl mock-core-esb spring-boot:run
run-notification: ## Run notification-service on :8083
	$(MVN) -pl notification-service spring-boot:run
run-audit: ## Run audit-service on :8084
	$(MVN) -pl audit-service spring-boot:run

fe-install: ## Install frontend dependencies
	cd frontend && npm ci
fe-dev: ## Next.js dev server on :3000
	cd frontend && npm run dev
fe-build: ## Production build of the frontend
	cd frontend && npm run build
fe-lint: ## Lint the frontend
	cd frontend && npm run lint

health: ## Ping /actuator/health of every service
	@for p in 8081 8082 8083 8084; do \
	  printf "%-6s " $$p; curl -s -o /dev/null -w "%{http_code}\n" --max-time 2 http://localhost:$$p/actuator/health || echo "down"; \
	done
