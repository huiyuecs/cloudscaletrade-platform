.PHONY: help build up down logs test clean

help: ## Show this help message
	@echo 'Usage: make [target]'
	@echo ''
	@echo 'Available targets:'
	@awk 'BEGIN {FS = ":.*?## "} /^[a-zA-Z_-]+:.*?## / {printf "  %-15s %s\n", $$1, $$2}' $(MAKEFILE_LIST)

build: ## Build all Docker images
	docker compose build

up: ## Start all services
	docker compose up -d
	@echo "Waiting for services to be healthy..."
	@sleep 10
	@echo "Services should be ready. Check with: make logs"

down: ## Stop all services
	docker compose down

logs: ## Show logs from all services
	docker compose logs -f

logs-ingestion: ## Show logs from ingestion service
	docker compose logs -f ingestion-service

logs-processing: ## Show logs from processing service
	docker compose logs -f processing-service

logs-storage: ## Show logs from storage service
	docker compose logs -f storage-service

test: ## Run API tests
	@echo "Testing ingestion service..."
	@curl -s http://localhost:8000/health | jq . || echo "Ingestion service not ready"
	@echo "Testing processing service..."
	@curl -s http://localhost:8001/health | jq . || echo "Processing service not ready"
	@echo "Testing storage service..."
	@curl -s http://localhost:8002/health | jq . || echo "Storage service not ready"
	@echo "Running example API script..."
	@bash examples/test_api.sh || echo "Make sure jq is installed: brew install jq"

health: ## Check health of all services
	@echo "Ingestion Service:"
	@curl -s http://localhost:8000/health | jq . || echo "Not available"
	@echo "\nProcessing Service:"
	@curl -s http://localhost:8001/health | jq . || echo "Not available"
	@echo "\nStorage Service:"
	@curl -s http://localhost:8002/health | jq . || echo "Not available"

clean: ## Remove all containers, volumes, and images
	docker compose down -v
	docker system prune -f

k8s-deploy: ## Deploy to Kubernetes (requires kubectl)
	kubectl apply -k infrastructure/k8s/
	@echo "Deployment started. Check status with: kubectl get pods -n analytics-platform"

k8s-delete: ## Delete Kubernetes deployment
	kubectl delete -k infrastructure/k8s/

k8s-status: ## Check Kubernetes deployment status
	kubectl get pods -n analytics-platform
	kubectl get services -n analytics-platform
	kubectl get hpa -n analytics-platform


