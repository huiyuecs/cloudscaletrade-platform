#!/bin/bash

# Example API usage script for the Analytics Platform

BASE_URL="http://localhost:8000"

echo "=== Testing Analytics Platform API ==="
echo ""

# Health check
echo "1. Health Check"
curl -s "$BASE_URL/health" | jq .
echo ""

# Ingest a page view event
echo "2. Ingest Page View Event"
curl -s -X POST "$BASE_URL/events" \
  -H "Content-Type: application/json" \
  -d '{
    "event_type": "page_view",
    "user_id": "user123",
    "properties": {
      "page": "/home",
      "duration": 45,
      "value": 10.5
    }
  }' | jq .
echo ""

# Ingest a purchase event
echo "3. Ingest Purchase Event"
curl -s -X POST "$BASE_URL/events" \
  -H "Content-Type: application/json" \
  -d '{
    "event_type": "purchase",
    "user_id": "user123",
    "properties": {
      "product_id": "prod456",
      "amount": 99.99,
      "value": 99.99
    }
  }' | jq .
echo ""

# Ingest another page view
echo "4. Ingest Another Page View"
curl -s -X POST "$BASE_URL/events" \
  -H "Content-Type: application/json" \
  -d '{
    "event_type": "page_view",
    "user_id": "user456",
    "properties": {
      "page": "/products",
      "duration": 120
    }
  }' | jq .
echo ""

# Get recent events for a user
echo "5. Get Recent Events for user123"
curl -s "$BASE_URL/events/recent/user123" | jq .
echo ""

# Get aggregations
echo "6. Get All Aggregations"
curl -s "http://localhost:8001/aggregations" | jq .
echo ""

# Get specific aggregation
echo "7. Get Page View Aggregation"
curl -s "http://localhost:8001/aggregations/page_view" | jq .
echo ""

# Query stored events
echo "8. Query Stored Events (page_view)"
curl -s "http://localhost:8002/events/page_view" | jq .
echo ""

# Query metrics
echo "9. Query Metrics (page_view_count)"
curl -s "http://localhost:8002/metrics/page_view_count" | jq .
echo ""

echo "=== Test Complete ==="


