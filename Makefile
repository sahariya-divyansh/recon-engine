.PHONY: help up down observability test verify bench format run demo

help: ## List targets
	@grep -E '^[a-z-]+:.*##' $(MAKEFILE_LIST) | awk -F':.*## ' '{printf "  %-14s %s\n", $$1, $$2}'

up: ## Start PostgreSQL and the app in Docker
	docker compose up -d --build

observability: ## Also start Prometheus (:9090) and Grafana (:3000)
	docker compose --profile observability up -d --build

down: ## Stop everything and delete the database volume
	docker compose --profile observability down -v

test: ## Unit and architecture tests (no Docker needed)
	./mvnw -B test

verify: ## Everything CI runs: format check, unit, architecture and integration tests
	./mvnw -B spotless:check verify

bench: ## Throughput benchmark; size with BENCH_TX=200000
	./mvnw -B -Pbenchmark verify -Dbench.transactions=$${BENCH_TX:-1000000}

format: ## Apply the code formatter
	./mvnw -B spotless:apply

run: ## Run the app locally against the PostgreSQL from docker compose
	docker compose up -d postgres && ./mvnw spring-boot:run

demo: ## Generate a business day, reconcile it and print the reports
	./scripts/demo.sh
