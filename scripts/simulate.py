#!/usr/bin/env python3
"""Drive a running Tomato backend: many orders, many moving riders, then check the dispatch invariants.

Needs EVAL_ENABLED=true on the server. Standard library only.
  python3 scripts/simulate.py --base http://localhost:8080 --secret whsec_aiopen_r2_test
"""
import argparse, hashlib, hmac, json, random, sys, threading, time, urllib.error, urllib.request, uuid
from collections import Counter

p = argparse.ArgumentParser()
p.add_argument("--base", default="http://localhost:8080")
p.add_argument("--secret", default="whsec_aiopen_r2_test")
p.add_argument("--riders", type=int, default=100)
p.add_argument("--orders", type=int, default=200)
p.add_argument("--seconds", type=int, default=120, help="window over which orders are placed")
p.add_argument("--drain", type=int, default=90, help="extra time to finish deliveries")
p.add_argument("--leg", type=float, default=3.0, help="simulated seconds per driving leg")
p.add_argument("--ignore", type=float, default=0.0, help="share of offers a rider lets expire")
p.add_argument("--lat", type=float, default=12.9716)
p.add_argument("--lng", type=float, default=77.5946)
args = p.parse_args()

lock = threading.Lock()
errors = Counter()
accepted_by = {}          # order_id -> set of riders whose accept succeeded
ready_at, offered_after, delivered, max_load = {}, {}, set(), [0]
stop = threading.Event()


def call(method, path, token=None, body=None, headers=None, raw=None):
    data = raw if raw is not None else (json.dumps(body).encode() if body is not None else None)
    req = urllib.request.Request(args.base + path, data=data, method=method)
    req.add_header("Content-Type", "application/json")
    if token:
        req.add_header("Authorization", "Bearer " + token)
    for k, v in (headers or {}).items():
        req.add_header(k, v)
    try:
        with urllib.request.urlopen(req, timeout=20) as res:
            text = res.read()
            return res.status, json.loads(text) if text else {}
    except urllib.error.HTTPError as e:
        text = e.read()
        return e.code, json.loads(text) if text else {}
    except OSError as e:
        return 0, {"error": {"code": type(e).__name__}}


def expect(step, result, *ok):
    status, body = result
    if status not in ok:
        with lock:
            errors[f"{step}: {status} {body.get('error', {}).get('code')}"] += 1
        return None
    return body


def rider_loop(rider):
    rid, token, carried = rider["id"], rider["token"], {}   # order_id -> [next_status, due]
    lat = args.lat + random.uniform(-0.01, 0.01)
    lng = args.lng + random.uniform(-0.01, 0.01)
    next_ping, ignored = 0, set()
    while not stop.is_set():
        now = time.time()
        if now >= next_ping:
            lat += random.uniform(-0.0004, 0.0004)
            lng += random.uniform(-0.0004, 0.0004)
            expect("ping", call("POST", f"/api/riders/{rid}/location", token, {"lat": lat, "lng": lng}), 204)
            next_ping = now + 5
        body = expect("offers", call("GET", f"/api/riders/{rid}/offers", token), 200)
        for offer in (body or {}).get("offers", []):
            oid = offer["order_id"]
            with lock:
                if oid in ready_at:
                    offered_after.setdefault(oid, time.time() - ready_at[oid])
            if oid in ignored or random.random() < args.ignore:
                ignored.add(oid)
                continue
            status, res = call("POST", f"/api/riders/{rid}/offers/{offer['offer_id']}/accept", token)
            if status == 200:
                carried[oid] = ["PICKED_UP", time.time() + args.leg]
                with lock:
                    accepted_by.setdefault(oid, set()).add(rid)
                    max_load[0] = max(max_load[0], len(carried))
            elif status != 409:
                expect("accept", (status, res), 200)
        for oid, (target, due) in list(carried.items()):
            if time.time() < due:
                continue
            if expect(target, call("POST", f"/api/orders/{oid}/status", token, {"status": target}), 200) is None:
                carried[oid][1] = time.time() + 1
            elif target == "PICKED_UP":
                carried[oid] = ["DELIVERED", time.time() + args.leg]
            else:
                del carried[oid]
                with lock:
                    delivered.add(oid)
        stop.wait(1.0)


def place_order(restaurant, customer):
    body = {"restaurant_id": restaurant["id"], "items": [{"name": "Meal", "qty": 1, "price": 150}]}
    order = expect("create", call("POST", "/api/orders", customer["token"], body,
                                  {"Idempotency-Key": str(uuid.uuid4())}), 201)
    if not order:
        return
    event = json.dumps({"id": "evt_" + uuid.uuid4().hex, "type": "payment.succeeded",
                        "data": {"order_id": order["id"], "amount": order["total"]}}).encode()
    t = str(int(time.time()))
    sig = hmac.new(args.secret.encode(), t.encode() + b"." + event, hashlib.sha256).hexdigest()
    if expect("webhook", call("POST", "/api/payments/webhook", raw=event,
                              headers={"X-Signature": f"t={t},v1={sig}"}), 200) is None:
        return
    for status in ("ACCEPTED", "READY"):
        if status == "READY":
            time.sleep(random.uniform(0.5, 2))
            with lock:
                ready_at[order["id"]] = time.time()
        expect(status, call("POST", f"/api/orders/{order['id']}/status", restaurant["token"],
                            {"status": status}), 200)


actors = expect("actors", call("POST", "/api/eval/actors", body={
    "riders": args.riders, "restaurants": 20, "customers": 100,
    "near": {"lat": args.lat, "lng": args.lng}, "rider_capacity": 2}), 200)
if not actors:
    sys.exit(f"Could not create actors (is EVAL_ENABLED=true?): {dict(errors)}")

riders = [threading.Thread(target=rider_loop, args=(r,), daemon=True) for r in actors["riders"]]
for t in riders:
    t.start()
time.sleep(2)

placers = []
for i in range(args.orders):
    t = threading.Thread(target=place_order, args=(random.choice(actors["restaurants"]),
                                                   actors["customers"][i % len(actors["customers"])]))
    t.start()
    placers.append(t)
    time.sleep(args.seconds / args.orders)
for t in placers:
    t.join()

deadline = time.time() + args.drain
while time.time() < deadline and len(delivered) < len(ready_at):
    time.sleep(2)
stop.set()
for t in riders:
    t.join(timeout=30)

double = sum(1 for r in accepted_by.values() if len(r) > 1)
waits = sorted(offered_after.values())
print(f"orders ready        {len(ready_at)}")
print(f"orders assigned     {len(accepted_by)}")
print(f"orders delivered    {len(delivered)}")
print(f"double assignments  {double}")
print(f"max rider load      {max_load[0]} (capacity 2)")
if waits:
    print(f"ready -> offer seen p50 {waits[len(waits)//2]:.1f}s  p95 {waits[int(len(waits)*.95)]:.1f}s")
print(f"unexpected errors   {dict(errors) or 'none'}")
sys.exit(1 if double or max_load[0] > 2 or errors else 0)
