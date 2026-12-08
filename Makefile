# FinFlow Engine — Developer & Live Demo Runbook. Run `make help`.
SHELL := /bin/bash
COMPOSE := docker compose -f infra/docker-compose.yml --env-file .env
PROD_COMPOSE := docker compose -f docker-compose.prod.yml --env-file .env

# Hardened JDK 21 auto-resolution (not shadowed by an older shell JAVA_HOME on macOS)
JDK21_HOME ?= $(shell /usr/libexec/java_home -v 21 2>/dev/null || echo "$$JAVA_HOME")
export JAVA_HOME := $(JDK21_HOME)
export PATH := $(JDK21_HOME)/bin:$(PATH)

MVN := cd services && ./mvnw -B
DEMO_DIR := .demo
DEMO_LOGS := $(DEMO_DIR)/logs
DEMO_PIDS := $(DEMO_DIR)/pids
K6 := k6

.DEFAULT_GOAL := help
.PHONY: help env java-version infra-up infra-down infra-reset infra-ps infra-logs \
	build test package \
	run-mock-core run-core run-payment run-notification run-audit \
	run-frontend fe-install fe-dev fe-build fe-lint fe-typecheck \
	demo-up demo-down demo-logs health \
	prod-up prod-up-obs prod-down prod-ps prod-logs \
	load-happy load-idem load-chaos load-all load-test

help: ## Show this help
	@grep -E '^[a-zA-Z0-9_-]+:.*?## ' $(MAKEFILE_LIST) | awk 'BEGIN {FS = ":.*?## "}; {printf "  \033[36m%-18s\033[0m %s\n", $$1, $$2}'

env: ## Create .env from .env.example if missing
	@test -f .env || (cp .env.example .env && echo "Created .env")

java-version: ## Print resolved JDK 21 home and version
	@echo "JAVA_HOME=$(JAVA_HOME)"
	@"$(JAVA_HOME)/bin/java" -version

# ---- Infrastructure (Docker Compose) ----

infra-up: env ## Start all infrastructure containers (Postgres, Redis, Kafka, MinIO, Prometheus, Grafana)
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

# ---- Backend Build & Tests (JDK 21) ----

build: ## Build + unit + integration tests for all services (Docker required)
	$(MVN) verify

test: ## Unit tests only (fast)
	$(MVN) test

package: ## Compile and package all 4 Spring Boot jars (skip tests)
	$(MVN) -DskipTests package

# ---- Run Individual Services (Foreground) ----

run-mock-core: ## Run mock-core-esb on :8082 (JDK 21)
	$(MVN) -pl mock-core-esb spring-boot:run

run-core: run-mock-core ## Alias for run-mock-core (:8082)

run-payment: ## Run payment-service on :8081 (JDK 21)
	$(MVN) -pl payment-service spring-boot:run

run-notification: ## Run notification-service on :8083 (JDK 21)
	$(MVN) -pl notification-service spring-boot:run

run-audit: ## Run audit-service on :8084 (JDK 21)
	$(MVN) -pl audit-service spring-boot:run

# ---- Frontend (React + Vite on :3000) ----

fe-install: ## Install frontend dependencies
	cd frontend && npm ci

run-frontend: ## Run Fintech Command Center (Vite dev server on :3000)
	cd frontend && npm run dev

fe-dev: run-frontend ## Alias for run-frontend (:3000)

fe-build: ## Production build of the frontend
	cd frontend && npm run build

fe-lint: ## Lint the frontend
	cd frontend && npm run lint

fe-typecheck: ## Typecheck the frontend (strict tsc)
	cd frontend && npm run typecheck

# ---- Live Demo Runbook (One-Command Full Stack) ----

demo-up: infra-up package ## Boot infra + all 4 Spring Boot services in background and wait for health
	@mkdir -p $(DEMO_LOGS) $(DEMO_PIDS)
	@echo "Starting FinFlow Engine services with JAVA_HOME=$(JAVA_HOME)..."
	@for pair in \
		"mock-core-esb:core:8082" \
		"payment-service:payment:8081" \
		"notification-service:notification:8083" \
		"audit-service:audit:8084"; do \
		IFS=":" read -r module short port <<< "$$pair"; \
		pidfile="$(DEMO_PIDS)/$$short.pid"; \
		if [ -f "$$pidfile" ] && kill -0 "$$(cat "$$pidfile")" 2>/dev/null; then \
			echo "  $$module (:$$port) already running (PID $$(cat "$$pidfile"))"; \
		else \
			jar=$$(ls services/$$module/target/$$module-*.jar | grep -v '\.original$$' | head -n 1); \
			nohup "$(JAVA_HOME)/bin/java" -jar "$$jar" > "$(DEMO_LOGS)/$$short.log" 2>&1 & \
			echo $$! > "$$pidfile"; \
			echo "  Started $$module (:$$port) PID=$$! log=$(DEMO_LOGS)/$$short.log"; \
		fi; \
	done
	@echo "Waiting up to 60s for all 4 services to report UP..."
	@for i in $$(seq 1 30); do \
		ok=0; \
		for p in 8081 8082 8083 8084; do \
			code=$$(curl -s -o /dev/null -w "%{http_code}" --max-time 2 http://localhost:$$p/actuator/health || echo 000); \
			if [ "$$code" = "200" ]; then ok=$$((ok + 1)); fi; \
		done; \
		if [ "$$ok" -eq 4 ]; then break; fi; \
		sleep 2; \
	done
	@$(MAKE) --no-print-directory health
	@echo ""
	@echo "Live Demo URLs:"
	@echo "  Command Center : http://localhost:3000  (start via: make run-frontend)"
	@echo "  Kafka UI       : http://localhost:8090"
	@echo "  MinIO Console  : http://localhost:9001"
	@echo "  Prometheus     : http://localhost:9090"
	@echo "  Grafana        : http://localhost:3001"

demo-down: ## Gracefully stop all 4 background Spring Boot services
	@if [ -d "$(DEMO_PIDS)" ]; then \
		for f in $(DEMO_PIDS)/*.pid; do \
			[ -e "$$f" ] || continue; \
			pid=$$(cat "$$f"); \
			name=$$(basename "$$f" .pid); \
			if kill -0 "$$pid" 2>/dev/null; then \
				kill -TERM "$$pid" 2>/dev/null || true; \
				echo "Stopped $$name (PID $$pid)"; \
			fi; \
			rm -f "$$f"; \
		done; \
	else \
		echo "No running demo services found."; \
	fi

demo-logs: ## Tail all 4 demo service logs simultaneously
	tail -f $(DEMO_LOGS)/*.log

health: ## Ping /actuator/health of all 4 services + Frontend :3000
	@for pair in "8081:payment-service" "8082:mock-core-esb" "8083:notification-service" "8084:audit-service"; do \
		IFS=":" read -r p name <<< "$$pair"; \
		body=$$(curl -s --max-time 2 -w "\n%{http_code}" http://localhost:$$p/actuator/health 2>/dev/null || printf "\ndown"); \
		code=$$(echo "$$body" | tail -n 1); \
		status=$$(echo "$$body" | sed '$$d' | grep -o '"status":"[^"]*"' | head -n 1 | cut -d'"' -f4); \
		printf "  :%-5s %-22s HTTP %-4s %s\n" "$$p" "$$name" "$$code" "$${status:-DOWN}"; \
	done
	@fe_code=$$(curl -s -o /dev/null -w "%{http_code}" --max-time 2 http://localhost:3000 || echo "down"); \
	printf "  :%-5s %-22s HTTP %s\n" "3000" "frontend (Vite)" "$$fe_code"

# ---- k6 Load & Resilience Test Suite ----

load-happy: ## Run k6 Scenario 1 — Happy Path sustained throughput
	@command -v $(K6) >/dev/null 2>&1 || { echo "Error: k6 not found. Install via: brew install k6"; exit 1; }
	$(K6) run load-tests/01-happy-path.js

load-idem: ## Run k6 Scenario 2 — 20x10 Duplicate Idempotency Storm
	@command -v $(K6) >/dev/null 2>&1 || { echo "Error: k6 not found. Install via: brew install k6"; exit 1; }
	$(K6) run load-tests/02-idempotency-storm.js

load-chaos: ## Run k6 Scenario 3 — Chaos Injection & Circuit Breaker Recovery
	@command -v $(K6) >/dev/null 2>&1 || { echo "Error: k6 not found. Install via: brew install k6"; exit 1; }
	$(K6) run load-tests/03-chaos-resilience.js

load-all: load-happy load-idem load-chaos ## Run all 3 k6 load & resilience suites sequentially
	@echo "All 3 k6 suites completed."

load-test: load-all ## Alias for load-all (run full k6 suite)

# ---- Production / OCI Always Free Backend + Caddy HTTPS ----

prod-up: env ## Build & start lean backend stack (4 services -Xmx384m + Caddy HTTPS + infra)
	$(PROD_COMPOSE) up -d --build
	@$(PROD_COMPOSE) ps

prod-up-obs: env ## Build & start backend stack + Observability (Prometheus, Grafana, Kafka UI)
	$(PROD_COMPOSE) --profile observability up -d --build
	@$(PROD_COMPOSE) --profile observability ps

prod-down: ## Stop production stack (keep volumes)
	$(PROD_COMPOSE) --profile observability down

prod-ps: ## Show status of production stack
	$(PROD_COMPOSE) --profile observability ps -a

prod-logs: ## Tail logs of production stack
	$(PROD_COMPOSE) --profile observability logs -f --tail=100
