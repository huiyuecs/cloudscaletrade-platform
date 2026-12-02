"""
Processing Service
Aggregate events and compute simple metrics
"""
from fastapi import FastAPI, HTTPException
from pydantic import BaseModel, Field, field_validator
from datetime import datetime, timezone
from typing import Optional, Dict, List
import httpx
import os
import logging
from prometheus_client import Counter, Histogram, generate_latest
from fastapi.responses import Response
from collections import defaultdict

# Configure logging
logging.basicConfig(
    level=logging.INFO,
    format='{"timestamp": "%(asctime)s", "level": "%(levelname)s", "service": "processing", "message": "%(message)s"}'
)
logger = logging.getLogger(__name__)

# Prometheus metrics
events_processed = Counter('events_processed_total', 'Total events processed')
events_failed = Counter('events_failed_total', 'Total events failed')
processing_time = Histogram('processing_seconds', 'Time spent processing')

app = FastAPI(title="Processing Service", version="1.0.0")

# Storage service URL
STORAGE_SERVICE_URL = os.getenv("STORAGE_SERVICE_URL", "http://storage-service:8002")
HTTP_TIMEOUT = float(os.getenv("HTTP_TIMEOUT", "5.0"))

# In-memory aggregations (in production, would use Redis or similar)
event_aggregations = defaultdict(lambda: {"count": 0, "last_updated": None})


class ProcessEvent(BaseModel):
    """Event model with validation"""
    event_type: str = Field(..., min_length=1, max_length=100, pattern="^[a-zA-Z0-9_]+$")
    user_id: str = Field(..., min_length=1, max_length=255)
    timestamp: Optional[datetime] = None
    properties: dict = Field(default_factory=dict)
    
    @field_validator('properties')
    @classmethod
    def validate_properties(cls, v):
        """Validate properties dict size"""
        if len(v) > 100:
            raise ValueError("Properties dict cannot exceed 100 items")
        return v
    
    @field_validator('timestamp', mode='before')
    @classmethod
    def parse_timestamp(cls, v):
        """Parse timestamp from ISO8601 string or epoch milliseconds"""
        if v is None:
            return None
        if isinstance(v, datetime):
            return v
        if isinstance(v, (int, float)):
            # Epoch milliseconds
            return datetime.fromtimestamp(v / 1000.0, tz=timezone.utc)
        if isinstance(v, str):
            # ISO8601 format
            try:
                v = v.replace("Z", "+00:00")
                return datetime.fromisoformat(v)
            except ValueError:
                raise ValueError(f"Invalid timestamp format: {v}")
        raise ValueError(f"Unsupported timestamp type: {type(v)}")


class MetricResult(BaseModel):
    metric_name: str
    value: float
    timestamp: datetime


@app.get("/health/live")
async def liveness_check():
    """Liveness probe - always returns OK if process is alive"""
    return {"status": "alive", "service": "processing"}


@app.get("/health/ready")
async def readiness_check():
    """Readiness probe - checks if service can process requests"""
    return {"status": "ready", "service": "processing"}


@app.get("/health")
async def health_check():
    """Legacy health check endpoint"""
    return await readiness_check()


@app.get("/metrics")
async def metrics():
    """Prometheus metrics endpoint"""
    return Response(content=generate_latest(), media_type="text/plain")


@app.post("/process")
async def process_event(event: ProcessEvent):
    with processing_time.time():
        """
        Process and aggregate analytics event
        """
        try:
            # Aggregate by event type
            aggregation_key = event.event_type
            event_aggregations[aggregation_key]["count"] += 1
            event_aggregations[aggregation_key]["last_updated"] = datetime.now(timezone.utc)
        
            # Compute simple metrics
            computed_metrics = compute_metrics(event)
        
            # Persist to storage service synchronously
            async with httpx.AsyncClient(timeout=HTTP_TIMEOUT) as client:
                try:
                    response = await client.post(
                        f"{STORAGE_SERVICE_URL}/store",
                        json={
                            "event": event.model_dump(mode="json"),
                            "metrics": [{**m.model_dump(mode="json"), "event_type": event.event_type} for m in computed_metrics]
                        },
                        timeout=HTTP_TIMEOUT
                    )
                    # Check response status - downstream failure should propagate
                    if response.status_code >= 400:
                        error_msg = f"Storage service returned {response.status_code}"
                        logger.error(f"{error_msg}: {response.text}")
                        events_failed.inc()
                        raise HTTPException(
                            status_code=502,
                            detail=f"Downstream service error: {error_msg}"
                        )
                except httpx.TimeoutException as e:
                    logger.error(f"Storage service timeout: {e}")
                    events_failed.inc()
                    raise HTTPException(status_code=504, detail="Storage service timeout")
                except httpx.RequestError as e:
                    logger.error(f"Storage service connection error: {e}")
                    events_failed.inc()
                    raise HTTPException(status_code=502, detail="Storage service unavailable")
        
            events_processed.inc()
            logger.info(f"Event processed: {event.event_type} for user {event.user_id}")
        
            return {
                "status": "processed",
                "aggregation_key": aggregation_key,
                "metrics": [m.model_dump(mode="json") for m in computed_metrics]
            }
        except HTTPException:
            raise
        except Exception as e:
            logger.error(f"Error processing event: {e}", exc_info=True)
            events_failed.inc()
            raise HTTPException(status_code=500, detail="Internal server error")


def compute_metrics(event: ProcessEvent) -> List[MetricResult]:
    """Compute simple metrics from event"""
    metrics = []
    timestamp = event.timestamp or datetime.now(timezone.utc)
    
    # Example: event count metric
    metrics.append(MetricResult(
        metric_name=f"{event.event_type}_count",
        value=1.0,
        timestamp=timestamp
    ))
    
    # Example: user activity metric
    if "value" in event.properties:
        try:
            value = float(event.properties.get("value", 0))
            metrics.append(MetricResult(
                metric_name=f"{event.event_type}_value",
                value=value,
                timestamp=timestamp
            ))
        except (ValueError, TypeError):
            logger.warning(f"Invalid value in properties: {event.properties.get('value')}")
    
    return metrics


@app.get("/aggregations/{event_type}")
async def get_aggregation(event_type: str):
    """Get aggregation for a specific event type"""
    if event_type not in event_aggregations:
        raise HTTPException(status_code=404, detail="Event type not found")
    
    agg = event_aggregations[event_type]
    return {
        "event_type": event_type,
        "count": agg["count"],
        "last_updated": agg["last_updated"].isoformat() if agg["last_updated"] else None
    }


@app.get("/aggregations")
async def get_all_aggregations():
    """Get all aggregations"""
    return {
        "aggregations": {
            k: {
                "count": v["count"],
                "last_updated": v["last_updated"].isoformat() if v["last_updated"] else None
            }
            for k, v in event_aggregations.items()
        }
    }


if __name__ == "__main__":
    import uvicorn
    uvicorn.run(app, host="0.0.0.0", port=8001)
