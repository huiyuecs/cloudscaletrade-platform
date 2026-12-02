# Architecture Documentation

## System Architecture

```
┌─────────────────────────────────────────────────────────────┐
│                     Client Applications                      │
└────────────────────────┬────────────────────────────────────┘
                         │
                         ▼
         ┌───────────────────────────────┐
         │   Ingestion Service (8000)   │
         │   - REST API                  │
         │   - Event validation          │
         │   - Redis caching             │
         └───────────┬───────────────────┘
                     │
         ┌───────────┴───────────┐
         │                       │
         ▼                       ▼
┌──────────────┐      ┌──────────────────┐
│    Redis     │      │ Processing       │
│   (Cache)    │      │ Service (8001)   │
│              │      │ - Aggregation    │
└──────────────┘      │ - Metrics        │
                      └────────┬─────────┘
                               │
                               ▼
                    ┌──────────────────┐
                    │  Storage Service │
                    │     (8002)       │
                    │  - PostgreSQL    │
                    │  - Persistence   │
                    └────────┬─────────┘
                             │
                             ▼
                    ┌──────────────────┐
                    │   PostgreSQL     │
                    │   (Database)     │
                    └──────────────────┘
```

## Component Details

### 1. Ingestion Service

**Purpose**: Entry point for analytics events

**Responsibilities**:
- Accept HTTP POST requests with analytics events
- Validate event structure
- Cache recent events in Redis
- Forward events to processing service

**Technology**: FastAPI, Redis

**Scaling**: Stateless, horizontally scalable

### 2. Processing Service

**Purpose**: Process and aggregate analytics events

**Responsibilities**:
- Receive events from ingestion service
- Compute metrics (counts, sums, etc.)
- Maintain in-memory aggregations
- Forward processed data to storage service

**Technology**: FastAPI

**Scaling**: Stateless, horizontally scalable

### 3. Storage Service

**Purpose**: Persistent storage layer

**Responsibilities**:
- Store events in PostgreSQL
- Store computed metrics
- Provide query endpoints for events and metrics
- Database schema management

**Technology**: FastAPI, SQLAlchemy, PostgreSQL

**Scaling**: Stateless (database handles persistence)

### 4. PostgreSQL Database

**Purpose**: Persistent data storage

**Schema**:
- `events` table: Raw analytics events
- `metrics` table: Computed metrics

**Technology**: PostgreSQL 15

**Scaling**: Vertical scaling or read replicas

### 5. Redis Cache

**Purpose**: Caching layer

**Usage**:
- Cache recent events for quick access

**Technology**: Redis 7

**Scaling**: Redis cluster mode for high availability

## Data Flow

### Event Ingestion Flow

1. Client sends POST request to `/events` endpoint
2. Ingestion service validates event
3. Event cached in Redis (key: `event:{user_id}:{event_type}`)
4. Event synchronously forwarded to processing service
5. Processing service computes metrics
6. Processed data synchronously sent to storage service
7. Storage service persists to PostgreSQL
8. Response returned to client

### Query Flow

1. Client requests recent events → Ingestion service queries Redis cache
2. Client requests aggregations → Processing service returns in-memory aggregations
3. Client requests stored data → Storage service queries PostgreSQL

## AWS Architecture Mapping

| AWS Service | Implementation | Purpose |
|------------|----------------|---------|
| EC2 | Kubernetes Pods | Compute resources |
| RDS | PostgreSQL Deployment | Managed database |
| S3 | PostgreSQL (structured) | Data storage |
| ElastiCache | Redis Deployment | Caching layer |
| CloudWatch | Prometheus + JSON Logs | Monitoring & Logging |
| Auto Scaling | Kubernetes HPA | Auto-scaling |
| Load Balancer | Kubernetes Service (LB) | Traffic distribution |

## Scalability Design

### Horizontal Scaling

- **Ingestion Service**: Stateless, scales based on request rate
- **Processing Service**: Stateless, scales based on processing load
- **Storage Service**: Stateless, scales based on query load

### Vertical Scaling

- **PostgreSQL**: Can be vertically scaled or use read replicas
- **Redis**: Can be scaled vertically or use cluster mode

### Auto-Scaling

Kubernetes HPA configured for:
- CPU utilization: 70%
- Memory utilization: 80%
- Min replicas: 2
- Max replicas: 10 (varies by service)

## Resilience Design

### Health Checks

- **Liveness Probe**: Ensures container is running
- **Readiness Probe**: Ensures service can accept traffic
- All services expose `/health` endpoint

### Failure Handling

- **Service Degradation**: Services continue operating if downstream fails
- **Database Connection Pooling**: Handles connection failures gracefully
- **Synchronous Processing**: Simple request-response flow, easier to debug

### High Availability

- Multiple replicas of each service
- Database persistent volumes
- Health checks and automatic restart

## Security Considerations

### Network Security

- Services communicate via internal Kubernetes network
- Only ingestion service exposed externally (LoadBalancer)
- Internal services use ClusterIP

### Secrets Management

- Database passwords stored in Kubernetes Secrets
- In production: Use sealed-secrets or external secret management

### Authentication (Future)

- API Gateway for authentication
- JWT tokens
- Rate limiting

## Monitoring & Observability

### Metrics

- Prometheus-compatible metrics on `/metrics` endpoint
- Custom metrics: events_received_total, events_processed_total, etc.
- Resource metrics: CPU, memory usage

### Logging

- JSON-structured logs (CloudWatch-compatible)
- Service name included in logs
- Timestamp and log level

### Tracing (Future)

- Distributed tracing with OpenTelemetry
- Request correlation IDs

## Performance Characteristics

### Latency

- **Event Ingestion**: < 100ms (with Redis caching)
- **Event Processing**: < 200ms
- **Storage**: < 300ms (depends on database)

### Throughput

- **Ingestion**: ~1000 events/second per pod
- **Processing**: ~500 events/second per pod
- **Storage**: ~200 writes/second per pod

### Capacity

- **Database**: Handles millions of events
- **Redis**: Limited by memory (configurable)
- **Throughput**: ~1000 events/second per ingestion pod (synchronous processing)

## Future Enhancements

1. **Message Queue**: Add Kafka or RabbitMQ for async processing if needed
2. **Service Mesh**: Add Istio for advanced traffic management
3. **API Gateway**: Add Kong or AWS API Gateway
4. **Caching Strategy**: Multi-layer caching (Redis + CDN)
5. **Data Pipeline**: Stream processing with Kafka Streams or Flink
6. **Analytics Dashboard**: Real-time analytics visualization
7. **Machine Learning**: Event prediction and anomaly detection
8. **Multi-Region**: Cross-region replication and failover


