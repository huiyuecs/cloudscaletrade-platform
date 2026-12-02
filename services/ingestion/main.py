"""
Data Ingestion Service
REST API to accept analytics events
"""
from fastapi import FastAPI, HTTPException, Query
from pydantic import BaseModel, Field, field_validator
from datetime import datetime, timezone
from typing import Optional
import redis
import httpx
import os
import logging
from prometheus_client import Counter, Histogram, generate_latest
from fastapi.responses import Response
from contextlib import asynccontextmanager

# Configure logging (CloudWatch-compatible JSON format)
logging.basicConfig(
    level=logging.INFO,
    format='{"timestamp": "%(asctime)s", "level": "%(levelname)s", "service": "ingestion", "message": "%(message)s"}'
)
logger = logging.getLogger(__name__)

# Prometheus metrics
events_received = Counter('events_received_total', 'Total events received')
events_failed = Counter('events_failed_total', 'Total events failed')
event_processing_time = Histogram('event_processing_seconds', 'Time spent processing events')

# Redis client - lazy initialization with fallback
redis_client: Optional[redis.Redis] = None
redis_enabled = False

# Processing service URL
PROCESSING_SERVICE_URL = os.getenv("PROCESSING_SERVICE_URL", "http://processing-service:8001")
HTTP_TIMEOUT = float(os.getenv("HTTP_TIMEOUT", "5.0"))


def get_redis_client() -> Optional[redis.Redis]:
    """Lazy initialization of Redis client with graceful degradation"""
    global redis_client, redis_enabled
    
    if redis_client is not None:
        # Check if connection is still alive
        try:
            redis_client.ping()
            return redis_client
        except Exception:
            # Connection lost, reset and try to reconnect
            logger.warning("Redis connection lost, resetting client")
            redis_client = None
            redis_enabled = False
    
    try:
        redis_client = redis.Redis(
            host=os.getenv("REDIS_HOST", "redis"),
            port=int(os.getenv("REDIS_PORT", 6379)),
            decode_responses=True,
            socket_connect_timeout=2,
            socket_timeout=2,
            retry_on_timeout=True,
            health_check_interval=30
        )
        # Test connection
        redis_client.ping()
        redis_enabled = True
        logger.info("Redis connection established")
        return redis_client
    except Exception as e:
        logger.warning(f"Redis connection failed, cache disabled: {e}")
        redis_enabled = False
        return None


class AnalyticsEvent(BaseModel):
    """Analytics event model with validation"""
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
                # Handle Z suffix
                v = v.replace("Z", "+00:00")
                return datetime.fromisoformat(v)
            except ValueError:
                raise ValueError(f"Invalid timestamp format: {v}")
        raise ValueError(f"Unsupported timestamp type: {type(v)}")


@asynccontextmanager
async def lifespan(app: FastAPI):
    """Startup: Initialize Redis connection"""
    get_redis_client()
    yield
    # Shutdown: Close Redis connection if exists
    global redis_client
    if redis_client:
        try:
            redis_client.close()
        except Exception:
            pass


app = FastAPI(title="Data Ingestion Service", version="1.0.0", lifespan=lifespan)


@app.get("/health/live")
async def liveness_check():
    """Liveness probe - always returns OK if process is alive"""
    return {"status": "alive", "service": "ingestion"}


@app.get("/health/ready")
async def readiness_check():
    """Readiness probe - checks core dependencies"""
    health_status = {
        "status": "ready",
        "service": "ingestion",
        "redis": "disabled"
    }
    
    # Check Redis (optional dependency)
    redis_client = get_redis_client()
    if redis_client:
        try:
            redis_client.ping()
            health_status["redis"] = "available"
        except Exception as e:
            health_status["redis"] = f"unavailable: {str(e)}"
    
    # Core service is ready even if Redis is down
    return health_status


@app.get("/health")
async def health_check():
    """Legacy health check endpoint (for backward compatibility)"""
    return await readiness_check()


@app.get("/metrics")
async def metrics():
    """Prometheus metrics endpoint"""
    return Response(content=generate_latest(), media_type="text/plain")


@app.post("/events")
async def ingest_event(event: AnalyticsEvent):
    with event_processing_time.time():
        """
        Ingest analytics event
        """
        try:
            # Set timestamp if not provided
            if not event.timestamp:
                event.timestamp = datetime.now(timezone.utc)
        
            # Cache recent events (optional, graceful degradation)
            redis_client = get_redis_client()
            if redis_client:
                try:
                    cache_key = f"event:{event.user_id}:{event.event_type}"
                    redis_client.setex(cache_key, 3600, str(event.timestamp))
                except Exception as e:
                    logger.warning(f"Redis cache write failed: {e}")
        
            # Forward to processing service synchronously
            async with httpx.AsyncClient(timeout=HTTP_TIMEOUT) as client:
                try:
                    response = await client.post(
                        f"{PROCESSING_SERVICE_URL}/process",
                        json=event.model_dump(mode="json"),
                        timeout=HTTP_TIMEOUT
                    )
                    # Check response status - downstream failure should propagate
                    if response.status_code >= 400:
                        error_msg = f"Processing service returned {response.status_code}"
                        logger.error(f"{error_msg}: {response.text}")
                        events_failed.inc()
                        raise HTTPException(
                            status_code=502,
                            detail=f"Downstream service error: {error_msg}"
                        )
                except httpx.TimeoutException as e:
                    logger.error(f"Processing service timeout: {e}")
                    events_failed.inc()
                    raise HTTPException(status_code=504, detail="Processing service timeout")
                except httpx.RequestError as e:
                    logger.error(f"Processing service connection error: {e}")
                    events_failed.inc()
                    raise HTTPException(status_code=502, detail="Processing service unavailable")
        
            events_received.inc()
            logger.info(f"Event ingested: {event.event_type} for user {event.user_id}")
        
            return {
                "status": "accepted",
                "event_id": f"{event.user_id}_{event.timestamp.isoformat()}",
                "timestamp": event.timestamp.isoformat()
            }
        except HTTPException:
            raise
        except Exception as e:
            logger.error(f"Error ingesting event: {e}", exc_info=True)
            events_failed.inc()
            raise HTTPException(status_code=500, detail="Internal server error")


@app.get("/events/recent/{user_id}")
async def get_recent_events(user_id: str, limit: int = Query(default=10, ge=1, le=100)):
    """Get recent events for a user (from cache)"""
    redis_client = get_redis_client()
    if not redis_client:
        raise HTTPException(status_code=503, detail="Cache unavailable")
    
    try:
        # Use SCAN instead of KEYS for better performance
        pattern = f"event:{user_id}:*"
        keys = []
        cursor = 0
        while len(keys) < limit:
            cursor, batch = redis_client.scan(cursor, match=pattern, count=100)
            keys.extend(batch)
            if cursor == 0:
                break
        return {"user_id": user_id, "recent_events": keys[:limit]}
    except Exception as e:
        logger.error(f"Error retrieving events: {e}")
        raise HTTPException(status_code=500, detail="Failed to retrieve events")


if __name__ == "__main__":
    import uvicorn
    uvicorn.run(app, host="0.0.0.0", port=8000)
