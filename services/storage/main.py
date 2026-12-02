"""
Storage Service
PostgreSQL persistence layer
"""
from fastapi import FastAPI, HTTPException, Query, Path
from pydantic import BaseModel, Field, field_validator
from datetime import datetime, timezone
from typing import Optional, List, Dict
from sqlalchemy import create_engine, Column, String, DateTime, Integer, JSON, Float, text
from sqlalchemy.ext.declarative import declarative_base
from sqlalchemy.orm import sessionmaker
from contextlib import asynccontextmanager
import os
import logging
from prometheus_client import Counter, Histogram, generate_latest
from fastapi.responses import Response

# Configure logging
logging.basicConfig(
    level=logging.INFO,
    format='{"timestamp": "%(asctime)s", "level": "%(levelname)s", "service": "storage", "message": "%(message)s"}'
)
logger = logging.getLogger(__name__)

# Prometheus metrics
records_stored = Counter('records_stored_total', 'Total records stored')
records_failed = Counter('records_failed_total', 'Total records failed')
storage_time = Histogram('storage_seconds', 'Time spent storing data')

# Database configuration
DB_HOST = os.getenv("DB_HOST", "postgres")
DB_PORT = os.getenv("DB_PORT", "5432")
DB_NAME = os.getenv("DB_NAME", "analytics")
DB_USER = os.getenv("DB_USER", "postgres")
DB_PASSWORD = os.getenv("DB_PASSWORD", "postgres")

DATABASE_URL = f"postgresql://{DB_USER}:{DB_PASSWORD}@{DB_HOST}:{DB_PORT}/{DB_NAME}"

# SQLAlchemy setup
engine = create_engine(
    DATABASE_URL,
    pool_pre_ping=True,
    pool_size=10,
    max_overflow=20,
    pool_timeout=30
)
SessionLocal = sessionmaker(autocommit=False, autoflush=False, bind=engine)
Base = declarative_base()


# Database models
class Event(Base):
    __tablename__ = "events"
    
    id = Column(Integer, primary_key=True, index=True)
    event_type = Column(String, index=True)
    user_id = Column(String, index=True)
    timestamp = Column(DateTime, index=True)
    properties = Column(JSON)


class Metric(Base):
    __tablename__ = "metrics"
    
    id = Column(Integer, primary_key=True, index=True)
    metric_name = Column(String, index=True)
    value = Column(Float)
    timestamp = Column(DateTime, index=True)
    event_type = Column(String, index=True)


# Create tables
def init_db():
    try:
        Base.metadata.create_all(bind=engine)
        logger.info("Database tables created successfully")
    except Exception as e:
        logger.error(f"Error creating tables: {e}")
        raise


def parse_timestamp(ts) -> datetime:
    """Parse timestamp from ISO8601 string or epoch milliseconds"""
    if ts is None:
        raise ValueError("Timestamp is required")
    if isinstance(ts, datetime):
        return ts
    if isinstance(ts, (int, float)):
        # Epoch milliseconds
        return datetime.fromtimestamp(ts / 1000.0, tz=timezone.utc)
    if isinstance(ts, str):
        # ISO8601 format
        try:
            # Handle Z suffix
            ts = ts.replace("Z", "+00:00")
            return datetime.fromisoformat(ts)
        except ValueError as e:
            raise ValueError(f"Invalid timestamp format: {ts}") from e
    raise ValueError(f"Unsupported timestamp type: {type(ts)}")


class EventData(BaseModel):
    """Validated event data"""
    event_type: str = Field(..., min_length=1, max_length=100, pattern="^[a-zA-Z0-9_]+$")
    user_id: str = Field(..., min_length=1, max_length=255)
    timestamp: datetime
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
    def validate_timestamp(cls, v):
        return parse_timestamp(v)


class MetricData(BaseModel):
    """Validated metric data"""
    metric_name: str = Field(..., min_length=1, max_length=255)
    value: float
    timestamp: datetime
    event_type: str = Field(..., min_length=1, max_length=100)
    
    @field_validator('timestamp', mode='before')
    @classmethod
    def validate_timestamp(cls, v):
        return parse_timestamp(v)


class StoreRequest(BaseModel):
    """Request model - accepts dict and validates"""
    event: Dict
    metrics: List[Dict]


@asynccontextmanager
async def lifespan(app: FastAPI):
    # Startup
    init_db()
    yield
    # Shutdown (if needed)


app = FastAPI(title="Storage Service", version="1.0.0", lifespan=lifespan)


@app.get("/health/live")
async def liveness_check():
    """Liveness probe - always returns OK if process is alive"""
    return {"status": "alive", "service": "storage"}


@app.get("/health/ready")
async def readiness_check():
    """Readiness probe - checks database connection"""
    try:
        with engine.connect() as conn:
            conn.execute(text("SELECT 1"))
        return {"status": "ready", "service": "storage", "database": "connected"}
    except Exception as e:
        logger.error(f"Readiness check failed: {e}")
        raise HTTPException(status_code=503, detail=f"Database unavailable: {str(e)}")


@app.get("/health")
async def health_check():
    """Legacy health check endpoint"""
    return await readiness_check()


@app.get("/metrics")
async def metrics():
    """Prometheus metrics endpoint"""
    return Response(content=generate_latest(), media_type="text/plain")


@app.post("/store")
async def store_data(data: StoreRequest):
    with storage_time.time():
        """
        Store event and metrics in PostgreSQL
        """
        # Validate and convert dict to models
        try:
            event_data = EventData(**data.event)
            metric_data_list = [MetricData(**m) for m in data.metrics]
        except Exception as e:
            logger.error(f"Validation error: {e}")
            raise HTTPException(status_code=400, detail=f"Invalid data format: {str(e)}")
    
        db = SessionLocal()
        try:
            # Store event
            event = Event(
                event_type=event_data.event_type,
                user_id=event_data.user_id,
                timestamp=event_data.timestamp,
                properties=event_data.properties
            )
            db.add(event)
            db.flush()
        
            # Store metrics (bulk insert for better performance)
            metrics_to_insert = [
                {
                    "metric_name": m.metric_name,
                    "value": m.value,
                    "timestamp": m.timestamp,
                    "event_type": m.event_type
                }
                for m in metric_data_list
            ]
        
            if metrics_to_insert:
                db.bulk_insert_mappings(Metric, metrics_to_insert)
        
            db.commit()
            records_stored.inc()
            logger.info(f"Stored event: {event_data.event_type} for user {event_data.user_id}")
        
            return {"status": "stored", "event_id": event.id}
        except Exception as e:
            db.rollback()
            logger.error(f"Error storing data: {e}", exc_info=True)
            records_failed.inc()
            raise HTTPException(status_code=500, detail="Failed to store data")
        finally:
            db.close()


@app.get("/events/{event_type}")
async def get_events(
    event_type: str = Path(..., pattern="^[a-zA-Z0-9_]+$", min_length=1, max_length=100),
    limit: int = Query(default=100, ge=1, le=1000)
):
    """Get events by type"""
    db = SessionLocal()
    try:
        events = db.query(Event).filter(Event.event_type == event_type).limit(limit).all()
        return {
            "events": [
                {
                    "id": e.id,
                    "event_type": e.event_type,
                    "user_id": e.user_id,
                    "timestamp": e.timestamp.isoformat(),
                    "properties": e.properties
                }
                for e in events
            ]
        }
    except Exception as e:
        logger.error(f"Error retrieving events: {e}", exc_info=True)
        raise HTTPException(status_code=500, detail="Failed to retrieve events")
    finally:
        db.close()


@app.get("/metrics/{metric_name}")
async def get_metrics(
    metric_name: str = Path(..., min_length=1, max_length=255),
    limit: int = Query(default=100, ge=1, le=1000)
):
    """Get metrics by name"""
    db = SessionLocal()
    try:
        metrics = db.query(Metric).filter(Metric.metric_name == metric_name).limit(limit).all()
        return {
            "metrics": [
                {
                    "id": m.id,
                    "metric_name": m.metric_name,
                    "value": m.value,
                    "timestamp": m.timestamp.isoformat(),
                    "event_type": m.event_type
                }
                for m in metrics
            ]
        }
    except Exception as e:
        logger.error(f"Error retrieving metrics: {e}", exc_info=True)
        raise HTTPException(status_code=500, detail="Failed to retrieve metrics")
    finally:
        db.close()


if __name__ == "__main__":
    import uvicorn
    uvicorn.run(app, host="0.0.0.0", port=8002)
