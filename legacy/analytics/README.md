# Cloud-Scale Analytics Platform

A minimal distributed analytics platform MVP built with FastAPI, PostgreSQL, Redis, and Kubernetes.

## Quick Start

Easiest way to get started locally:

```bash
make up          # Start all services
make health      # Check service status
make test        # Run some tests
make logs        # View logs
make down        # Stop services
```

Or just use docker-compose directly:

```bash
docker-compose up -d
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
docker-compose.yml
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

## CI/CD

GitHub Actions workflow is in `.github/workflows/ci-cd.yml`. Pushing to main branch will build images and deploy (requires kubectl credentials configured).

## License

MIT
