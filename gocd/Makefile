.PHONY: help start setup stop
.DEFAULT_GOAL := help

help:
	@awk 'BEGIN {FS = ":.*?## "} /^[a-zA-Z_-]+:.*?## / { printf "\033[36m%-30s\033[0m %s\n", $$1, $$2 }' $(MAKEFILE_LIST)

start: ## Build the plugin and start GoCD and Keycloak
	cd .. && ./gradlew assemble
	mkdir -p plugins
	cp "$$(ls -t ../build/libs/*.jar | head -n 1)" plugins/keycloak.jar
	docker compose up -d

setup: ## Create the gocd realm, client and users once Keycloak is up
	docker compose exec keycloak bash /tmp/setup.sh

stop: ## Stop and remove the servers
	docker compose down
	rm -rf plugins
