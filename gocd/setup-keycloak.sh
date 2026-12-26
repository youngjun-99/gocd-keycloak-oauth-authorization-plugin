#!/bin/bash
# Creates the `gocd` realm: the client GoCD logs in with, the `groups` scope the plugin requests, and some users whose
# password equals their username. Runs inside the Keycloak container, for both the E2E tests and docker-compose.yaml.
set -euo pipefail

GOCD_URL=${GOCD_URL:-http://localhost:8153}
ACCESS_TOKEN_LIFESPAN=${ACCESS_TOKEN_LIFESPAN:-300}

kcadm() { /opt/keycloak/bin/kcadm.sh "$@" --config /tmp/kcadm.config; }

kcadm config credentials --server http://localhost:8080 --realm master \
  --user "$KC_BOOTSTRAP_ADMIN_USERNAME" --password "$KC_BOOTSTRAP_ADMIN_PASSWORD"

kcadm create realms -s realm=gocd -s enabled=true -s "accessTokenLifespan=$ACCESS_TOKEN_LIFESPAN" \
  -s eventsEnabled=true -s 'enabledEventTypes=["LOGIN", "LOGIN_ERROR", "REFRESH_TOKEN"]'

client=$(kcadm create clients -r gocd -i -s clientId=gocd -s secret=gocd-secret -s publicClient=false \
  -s "redirectUris=[\"$GOCD_URL/go/plugin/cd.go.authorization.keycloak/authenticate\"]" \
  -s 'attributes={"pkce.code.challenge.method": "S256"}')

# Keycloak has no `groups` scope out of the box and refuses logins that request an unknown one.
scope=$(kcadm create client-scopes -r gocd -i -s name=groups -s protocol=openid-connect \
  -s 'protocolMappers=[{"name": "groups", "protocol": "openid-connect", "protocolMapper": "oidc-group-membership-mapper",
       "config": {"claim.name": "groups", "full.path": "false", "userinfo.token.claim": "true"}}]')
kcadm update "clients/$client/optional-client-scopes/$scope" -r gocd -b '{}'

kcadm create groups -r gocd -s name=gocd-admins
for user in alice bob carol; do
  kcadm create users -r gocd -s "username=$user" -s "email=$user@example.com" -s emailVerified=true \
    -s "firstName=${user^}" -s lastName=Kim -s enabled=true \
    -s "groups=$([ "$user" = alice ] && echo '["gocd-admins"]' || echo '[]')"
  kcadm set-password -r gocd --username "$user" --new-password "$user"
done
