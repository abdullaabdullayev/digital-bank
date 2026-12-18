#!/usr/bin/env bash
# Builds all service images, starts a kind cluster and deploys the local overlay.
#   ./k8s/kind-up.sh            -> gateway on http://localhost:8080, Keycloak on http://localhost:8180
#   kind delete cluster --name digital-bank   to remove everything
set -euo pipefail

CLUSTER=digital-bank
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
SERVICES=(account-service transfer-service exchange-rate-service notification-service gateway)

for tool in docker kind kubectl; do
  command -v "$tool" > /dev/null || { echo "missing tool: $tool" >&2; exit 1; }
done

if [ ! -f "$ROOT/k8s/overlays/local/secrets.env" ]; then
  cp "$ROOT/k8s/overlays/local/secrets.env.example" "$ROOT/k8s/overlays/local/secrets.env"
  echo "created k8s/overlays/local/secrets.env from the example - change the passwords for anything but a demo"
fi

if ! kind get clusters | grep -qx "$CLUSTER"; then
  kind create cluster --name "$CLUSTER" --config "$ROOT/k8s/overlays/local/kind-config.yaml"
fi

for svc in "${SERVICES[@]}"; do
  echo "building $svc"
  docker build -q --build-arg SERVICE="$svc" -t "digital-bank/$svc:dev" "$ROOT"
  kind load docker-image --name "$CLUSTER" "digital-bank/$svc:dev"
done

kubectl kustomize --load-restrictor=LoadRestrictionsNone "$ROOT/k8s/overlays/local" | kubectl apply -f -

echo "waiting for the infrastructure..."
kubectl -n digital-bank rollout status statefulset/postgres --timeout=180s
kubectl -n digital-bank rollout status statefulset/kafka --timeout=180s
kubectl -n digital-bank rollout status deployment/keycloak --timeout=300s
echo "waiting for the services..."
for svc in "${SERVICES[@]}"; do
  kubectl -n digital-bank rollout status "deployment/$svc" --timeout=300s
done

echo
echo "digital-bank is running: gateway http://localhost:8080, Keycloak http://localhost:8180"
