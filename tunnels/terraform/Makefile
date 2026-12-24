ENV_FILE := $(CURDIR)/.env
LOAD_ENV := if [ -f "$(ENV_FILE)" ]; then set -a; . "$(ENV_FILE)"; set +a; fi

# cf-ts-durable-object or cf-go-container
TUNNEL ?= cf-ts-durable-object

.PHONY: bootstrap plan apply

# Creates the state bucket. Run once.
bootstrap:
	@$(LOAD_ENV); terraform -chdir=bootstrap init && terraform -chdir=bootstrap apply

plan:
	@$(LOAD_ENV); terraform -chdir=$(TUNNEL) init -input=false && terraform -chdir=$(TUNNEL) plan

apply:
	@$(LOAD_ENV); terraform -chdir=$(TUNNEL) init -input=false && terraform -chdir=$(TUNNEL) apply
