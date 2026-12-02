# Cloud-Scale Analytics Platform — Python / FastAPI

A Python / FastAPI analytics prototype with ingestion, processing and storage services, PostgreSQL, Redis, and Kubernetes manifests.

Local APIs use ports 8000/8001/8002. PostgreSQL and Redis are available on localhost ports 15433 and 16380, so this stack can run alongside the Java trading demo.

Looking for the Java trading project? See **[CloudScaleTrade — Java / Spring Boot](https://github.com/huiyuecs/cloudscaletrade-java)**. This repository is the separate Python analytics project; the Java repository contains the Kafka trading pipeline and React frontend.

## Architecture

```mermaid
flowchart LR
    Client[HTTP client] --> Ingestion[Python / FastAPI ingestion]
    Ingestion --> Cache[(Redis recent-event cache)]
    Ingestion -->|Synchronous HTTP| Processing[Python / FastAPI processing]
    Processing -->|Synchronous HTTP| Storage[Python / FastAPI storage]
    Storage --> DB[(PostgreSQL)]
```

This prototype forwards events synchronously over HTTP. Aggregations are in memory and reset on process restart; persisted events and metrics live in PostgreSQL. It does not use the Java project's Kafka/outbox delivery guarantees.

## Quick Start

Easiest way to get started locally:

```bash
make up          # Start all services
make health      # Check service status
make test        # Run some tests
make logs        # View logs
make down        # Stop services
```

Or just use docker compose directly:

```bash
docker compose up -d
```

Wait a few seconds for services to start, then try:

```bash
curl http://localhost:8000/health
```

## Services

The platform has 3 main services:

- **ingestion-service** (port 8000) - Entry point for analytics events. Caches data in Redis and synchronously forwards to processing service
- **processing-service** (port 8001) - Processes events and computes metrics, maintains in-memory aggregations
- **storage-service** (port 8002) - Persists data to PostgreSQL and provides query endpoints

Infrastructure:
- PostgreSQL - Data persistence
- Redis - Caching layer

## API Examples

Send an event:

```bash
curl -X POST http://localhost:8000/events \
  -H "Content-Type: application/json" \
  -d '{
    "event_type": "page_view",
    "user_id": "user123",
    "properties": {
      "page": "/home",
      "duration": 45
    }
  }'
```

Query aggregations:

```bash
curl http://localhost:8001/aggregations
curl http://localhost:8001/aggregations/page_view
```

Query stored events:

```bash
curl http://localhost:8002/events/page_view
curl http://localhost:8002/metrics/page_view_count
```

There's a more complete test script in `examples/test_api.sh` (requires `jq`).

## Kubernetes Deployment

First build the images (update with your own registry):

```bash
docker build -t your-registry/analytics-ingestion:latest -f services/ingestion/Dockerfile .
docker build -t your-registry/analytics-processing:latest -f services/processing/Dockerfile .
docker build -t your-registry/analytics-storage:latest -f services/storage/Dockerfile .
```

Then update image names in `infrastructure/k8s/*-deployment.yaml` and deploy:

```bash
kubectl apply -k infrastructure/k8s/
kubectl get pods -n analytics-platform
```

K8s configs include health checks, HPA autoscaling, and resource limits.

## Monitoring & Logging

Each service exposes `/health` and `/metrics` endpoints. Logs are in JSON format, easy to integrate with CloudWatch or ELK.

Main metrics:
- `events_received_total` - Total events ingested
- `events_processed_total` - Total events processed
- `records_stored_total` - Total records stored

## Project Structure

```
services/          # Microservices
infrastructure/    # K8s configs
.github/          # CI/CD
docker compose.yml
Makefile          # Common commands
```

## Development

Run a service individually:

```bash
cd services/ingestion
pip install -r ../../requirements.txt
python main.py
```

Note that storage service needs PostgreSQL running first, and ingestion service needs Redis.

## Production Notes

This is an MVP. For production use, consider:

- Add message queue (Kafka or RabbitMQ) for async processing if needed
- Add API Gateway for rate limiting and auth
- Use RDS or managed database with backups
- Add Service Mesh (Istio/Linkerd) for traffic management
- Set up proper monitoring/alerting (Prometheus + Grafana)
- Enable TLS/HTTPS
- Improve error handling and retry logic

See `DEPLOYMENT.md` for detailed deployment instructions and `ARCHITECTURE.md` for architecture details.

## Verification

Local Compose verification on December 2, 2026 passed: all three services became ready, an ingested event reached PostgreSQL, its count metric was stored, and invalid query limits returned HTTP 422. Run the same asserted check after starting the stack:

```bash
python3 tests/smoke.py
```

## CI/CD

GitHub Actions workflow is in `.github/workflows/ci-cd.yml`. It checks Python syntax, builds the Compose stack, and verifies service health plus an asserted HTTP ingestion-to-storage smoke test. It does not publish images or deploy to Kubernetes automatically.

## License

MIT
