# Deployment Guide

## Local Development Deployment

### Quick Start

```bash
# Start all services
make up

# Check health
make health

# View logs
make logs

# Run tests
make test

# Stop services
make down
```

### Manual Steps

1. **Start services**
   ```bash
   docker-compose up -d
   ```

2. **Wait for services to be ready** (check logs)
   ```bash
   docker-compose logs -f
   ```

3. **Verify services**
   ```bash
   curl http://localhost:8000/health
   curl http://localhost:8001/health
   curl http://localhost:8002/health
   ```

4. **Test API**
   ```bash
   ./examples/test_api.sh
   ```

## Kubernetes Deployment

### Prerequisites

- Kubernetes cluster (minikube, EKS, GKE, AKS)
- kubectl configured
- Container registry access

### Step 1: Build and Push Images

Update image names in Kubernetes manifests to match your registry:

```bash
# Build images
docker build -t your-registry/analytics-ingestion:latest -f services/ingestion/Dockerfile .
docker build -t your-registry/analytics-processing:latest -f services/processing/Dockerfile .
docker build -t your-registry/analytics-storage:latest -f services/storage/Dockerfile .

# Push to registry
docker push your-registry/analytics-ingestion:latest
docker push your-registry/analytics-processing:latest
docker push your-registry/analytics-storage:latest
```

### Step 2: Update Kubernetes Manifests

Edit `infrastructure/k8s/*-deployment.yaml` files to use your image names:

```yaml
image: your-registry/analytics-ingestion:latest
```

### Step 3: Configure Secrets

Update `infrastructure/k8s/secrets.yaml` with production credentials:

```yaml
apiVersion: v1
kind: Secret
metadata:
  name: postgres-secret
  namespace: analytics-platform
type: Opaque
stringData:
  password: "your-secure-password"
```

Or use sealed-secrets or external secret management.

### Step 4: Deploy

```bash
# Deploy all resources
kubectl apply -k infrastructure/k8s/

# Or use Makefile
make k8s-deploy
```

### Step 5: Verify Deployment

```bash
# Check pods
kubectl get pods -n analytics-platform

# Check services
kubectl get services -n analytics-platform

# Check HPA
kubectl get hpa -n analytics-platform

# View logs
kubectl logs -n analytics-platform -l app=ingestion-service

# Port forward to test
kubectl port-forward -n analytics-platform svc/ingestion-service 8000:8000
```

### Step 6: Access Services

#### Using Port Forwarding

```bash
# Ingestion Service
kubectl port-forward -n analytics-platform svc/ingestion-service 8000:8000

# Processing Service
kubectl port-forward -n analytics-platform svc/processing-service 8001:8001

# Storage Service
kubectl port-forward -n analytics-platform svc/storage-service 8002:8002
```

#### Using LoadBalancer (Cloud Providers)

If using a cloud provider, the ingestion-service is configured as LoadBalancer type and will get an external IP:

```bash
kubectl get svc -n analytics-platform ingestion-service
```

#### Using Ingress (Recommended for Production)

Create an Ingress resource:

```yaml
apiVersion: networking.k8s.io/v1
kind: Ingress
metadata:
  name: analytics-ingress
  namespace: analytics-platform
spec:
  rules:
  - host: api.yourdomain.com
    http:
      paths:
      - path: /
        pathType: Prefix
        backend:
          service:
            name: ingestion-service
            port:
              number: 8000
```

## CI/CD Deployment

The GitHub Actions workflow automatically:

1. **On Push to Main**:
   - Builds Docker images
   - Runs tests
   - Pushes images to registry
   - Deploys to Kubernetes (configure kubectl credentials)

### Setting Up CI/CD

1. **Configure GitHub Secrets**:
   - `KUBECONFIG` or cluster credentials
   - Container registry credentials (if using private registry)

2. **Update Workflow** (`.github/workflows/ci-cd.yml`):
   - Update image registry URLs
   - Configure kubectl authentication
   - Set deployment environment

3. **Push to Main Branch**:
   ```bash
   git push origin main
   ```

## Production Considerations

### Security

1. **Secrets Management**:
   - Use Kubernetes Secrets with encryption at rest
   - Consider Sealed Secrets or External Secrets Operator
   - Use AWS Secrets Manager, HashiCorp Vault, etc.

2. **Network Policies**:
   - Restrict pod-to-pod communication
   - Use NetworkPolicy resources

3. **RBAC**:
   - Configure Role-Based Access Control
   - Limit service account permissions

4. **TLS/HTTPS**:
   - Enable TLS for all services
   - Use cert-manager for certificate management

### Monitoring

1. **Prometheus + Grafana**:
   - Deploy Prometheus operator
   - Configure service monitors
   - Set up Grafana dashboards

2. **Logging**:
   - Centralized logging with ELK stack
   - CloudWatch Logs (AWS)
   - Fluentd/Fluent Bit for log collection

3. **Alerting**:
   - Configure alerts for service health
   - Set up PagerDuty/OpsGenie integration

### Scaling

1. **HPA Configuration**:
   - Adjust min/max replicas based on load
   - Configure custom metrics if needed

2. **Database Scaling**:
   - Use managed PostgreSQL (RDS, Cloud SQL)
   - Configure read replicas
   - Implement connection pooling

3. **Cache Scaling**:
   - Use managed Redis (ElastiCache)
   - Configure Redis cluster mode

### Backup and Disaster Recovery

1. **Database Backups**:
   - Automated daily backups
   - Point-in-time recovery
   - Cross-region replication

2. **Application State**:
   - Backup Redis data
   - Document recovery procedures

## Troubleshooting

### Services Not Starting

```bash
# Check pod status
kubectl describe pod <pod-name> -n analytics-platform

# Check logs
kubectl logs <pod-name> -n analytics-platform

# Check events
kubectl get events -n analytics-platform --sort-by='.lastTimestamp'
```

### Database Connection Issues

```bash
# Check PostgreSQL pod
kubectl logs -n analytics-platform -l app=postgres

# Test connection
kubectl exec -it -n analytics-platform <postgres-pod> -- psql -U postgres -d analytics
```

### Redis Connection Issues

```bash
# Check Redis pod
kubectl logs -n analytics-platform -l app=redis

# Test connection
kubectl exec -it -n analytics-platform <redis-pod> -- redis-cli ping
```

### Health Check Failures

```bash
# Check health endpoint manually
kubectl exec -it -n analytics-platform <pod-name> -- curl http://localhost:8000/health

# Check probe configuration
kubectl describe pod <pod-name> -n analytics-platform | grep -A 10 "Liveness\|Readiness"
```

## Rollback

### Rollback Deployment

```bash
# View deployment history
kubectl rollout history deployment/<deployment-name> -n analytics-platform

# Rollback to previous version
kubectl rollout undo deployment/<deployment-name> -n analytics-platform

# Rollback to specific revision
kubectl rollout undo deployment/<deployment-name> --to-revision=2 -n analytics-platform
```

### Delete Deployment

```bash
# Delete all resources
kubectl delete -k infrastructure/k8s/

# Or use Makefile
make k8s-delete
```


