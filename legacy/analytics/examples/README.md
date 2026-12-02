# Example Scripts

## test_api.sh

A bash script that demonstrates API usage for the analytics platform.

### Prerequisites

- `curl` installed
- `jq` installed (for JSON formatting)
- All services running (via `docker-compose up`)

### Usage

```bash
./examples/test_api.sh
```

The script will:
1. Check service health
2. Ingest sample analytics events
3. Query aggregations
4. Query stored events and metrics

### Manual Testing

You can also test individual endpoints manually:

```bash
# Health check
curl http://localhost:8000/health

# Ingest event
curl -X POST http://localhost:8000/events \
  -H "Content-Type: application/json" \
  -d '{
    "event_type": "page_view",
    "user_id": "user123",
    "properties": {"page": "/home"}
  }'

# Get aggregations
curl http://localhost:8001/aggregations

# Query events
curl http://localhost:8002/events/page_view
```


