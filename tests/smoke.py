"""HTTP contract check against the running Python analytics Compose stack."""
import json
import uuid
from urllib.error import HTTPError
from urllib.request import Request, urlopen


def call(port, path, payload=None):
    request = Request(
        f"http://localhost:{port}{path}",
        data=None if payload is None else json.dumps(payload).encode(),
        headers={"Content-Type": "application/json"},
    )
    with urlopen(request, timeout=20) as response:
        return json.load(response)


for port in (8000, 8001, 8002):
    assert call(port, "/health/ready")["status"] == "ready"

event_type = "smoke_" + uuid.uuid4().hex
payload = {"event_type": event_type, "user_id": "ci-smoke", "properties": {"value": 12.5}}
assert call(8000, "/events", payload)["status"] == "accepted"
assert call(8001, "/aggregations/" + event_type)["count"] == 1
stored = call(8002, "/events/" + event_type)["events"]
assert len(stored) == 1 and stored[0]["properties"]["value"] == 12.5
metrics = call(8002, "/metrics/" + event_type + "_count")["metrics"]
assert len(metrics) == 1 and metrics[0]["value"] == 1
assert metrics[0]["event_type"] == event_type
for path in ("/events/" + event_type + "?limit=0", "/metrics/" + event_type + "_count?limit=1001"):
    try:
        call(8002, path)
    except HTTPError as error:
        assert error.code == 422
    else:
        raise AssertionError("Invalid query limit was accepted")
print(json.dumps({"result": "PASS", "event_type": event_type, "persisted_events": len(stored), "verified_count_metrics": len(metrics)}))
