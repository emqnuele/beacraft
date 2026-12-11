# BeaCraft — Fabric 1.21.1 mod build env
# portable, self-contained: java lives in ./.jdk, nothing touches the global OS

.ONESHELL:
SHELL := /bin/bash

JAVA_VERSION := $(shell grep -E '^java_version=' gradle.properties | cut -d= -f2 | tr -d '\r')
JDK_DIR      := $(CURDIR)/.jdk
JAVA_HOME    := $(JDK_DIR)/current
JAVA         := $(JAVA_HOME)/bin/java
GRADLEW      := JAVA_HOME="$(JAVA_HOME)" ./gradlew
MC_VERSION   := $(shell grep -E '^minecraft_version=' gradle.properties | cut -d= -f2 | tr -d '\r')
BARITONE_JAR := libs/baritone-api-$(MC_VERSION).jar

export JAVA_HOME

.DEFAULT_GOAL := help

## help: show this help
.PHONY: help
help:
	@echo "BeaCraft — comandi disponibili:"
	@echo ""
	@grep -E '^## ' $(MAKEFILE_LIST) | sed 's/## /  make /'
	@echo ""

## setup: scarica e installa un JDK 21 portabile in ./.jdk (solo se assente)
.PHONY: setup
setup:
	@# one shell for the whole recipe: macos ships make 3.81, which ignores .ONESHELL
	@if [ -x "$(JAVA)" ] && [ "$$( "$(JAVA)" -version 2>&1 | head -1 | sed -E 's/.*"([0-9]+).*/\1/' )" = "$(JAVA_VERSION)" ]; then \
		echo "JDK gia' presente: $$( "$(JAVA)" -version 2>&1 | head -1 )"; \
	else \
		if [ -x "$(JAVA)" ]; then echo ">> il JDK locale non e' il $(JAVA_VERSION), riscarico..."; rm -rf "$(JDK_DIR)"; fi; \
		echo ">> nessun JDK locale, scarico Temurin $(JAVA_VERSION) portabile..."; \
		os=$$(uname -s); arch=$$(uname -m); \
		case "$$os" in Darwin) p_os=mac;; Linux) p_os=linux;; *) echo "OS non supportato: $$os"; exit 1;; esac; \
		case "$$arch" in arm64|aarch64) p_arch=aarch64;; x86_64|amd64) p_arch=x64;; *) echo "arch non supportata: $$arch"; exit 1;; esac; \
		url="https://api.adoptium.net/v3/binary/latest/$(JAVA_VERSION)/ga/$$p_os/$$p_arch/jdk/hotspot/normal/eclipse"; \
		mkdir -p "$(JDK_DIR)/tmp"; \
		echo ">> download: $$url"; \
		curl -sL -o "$(JDK_DIR)/tmp/jdk.tar.gz" "$$url"; \
		tar -xzf "$(JDK_DIR)/tmp/jdk.tar.gz" -C "$(JDK_DIR)/tmp"; \
		home=$$(find "$(JDK_DIR)/tmp" -type d -name Home -path '*Contents*' 2>/dev/null | head -1); \
		if [ -z "$$home" ]; then home=$$(dirname $$(dirname $$(find "$(JDK_DIR)/tmp" -type f -name java -path '*/bin/*' | head -1))); fi; \
		rm -rf "$(JDK_DIR)/jdk"; mv "$$(dirname $$(dirname $$home))" "$(JDK_DIR)/jdk" 2>/dev/null || mv "$$home" "$(JDK_DIR)/jdk"; \
		relhome=$$(find "$(JDK_DIR)/jdk" -type d -name Home -path '*Contents*' | head -1); \
		[ -z "$$relhome" ] && relhome="$(JDK_DIR)/jdk"; \
		ln -sfn "$$relhome" "$(JAVA_HOME)"; \
		rm -rf "$(JDK_DIR)/tmp"; \
		echo ">> JDK pronto: $$( "$(JAVA)" -version 2>&1 | head -1 )"; \
	fi

## compile: compila le classi (senza creare il jar)
.PHONY: compile
compile: setup $(BARITONE_JAR)
	@$(GRADLEW) classes

## test: esegue i test unitari (pathfinding)
.PHONY: test
test: setup $(BARITONE_JAR)
	@$(GRADLEW) test

## baritone-api: ricompila il jar dell'API di Baritone in libs/ (serve solo per compilare)
.PHONY: baritone-api
baritone-api: setup
	@mcv=$$(grep -E '^minecraft_version=' gradle.properties | cut -d= -f2 | tr -d '\r'); \
	tmp=$$(mktemp -d); \
	echo ">> clono baritone branch $$mcv..."; \
	git clone --depth 1 --branch "$$mcv" https://github.com/MeteorDevelopment/baritone.git "$$tmp/baritone" >/dev/null 2>&1 || { echo "nessun branch $$mcv su MeteorDevelopment/baritone"; exit 1; }; \
	( cd "$$tmp/baritone" && JAVA_HOME="$(JAVA_HOME)" ./gradlew apiClasses --console=plain >/dev/null ) || { echo "build di baritone fallita"; exit 1; }; \
	mkdir -p libs; \
	"$(JAVA_HOME)/bin/jar" --create --file "libs/baritone-api-$$mcv.jar" -C "$$tmp/baritone/build/classes/java/api" .; \
	rm -rf "$$tmp"; \
	echo ">> libs/baritone-api-$$mcv.jar pronto"

# the api jar is not committed: whatever compiles builds it once
$(BARITONE_JAR):
	@$(MAKE) --no-print-directory baritone-api

## build: build completa + jar remappato della mod
.PHONY: build
build: setup $(BARITONE_JAR)
	@$(GRADLEW) build
	@echo ">> jar prodotti in build/libs:"
	@ls -1 build/libs/*.jar 2>/dev/null || true

## jar: mostra il path del jar pubblicabile (escludendo sources/dev)
.PHONY: jar
jar:
	@ls -1 build/libs/*.jar 2>/dev/null | grep -vE 'sources|dev' || echo "nessun jar, lancia: make build"

## run: avvia Minecraft con la mod (client Fabric)
.PHONY: run
run: setup $(BARITONE_JAR)
	@$(GRADLEW) runClient

## gensources: genera i sorgenti di Minecraft (per navigare l'API in IDE)
.PHONY: gensources
gensources: setup
	@$(GRADLEW) genSources

## clean: rimuove gli artefatti di build
.PHONY: clean
clean:
	@$(GRADLEW) clean 2>/dev/null || true
	@rm -rf build .gradle
	@echo ">> pulito."

## clean-all: clean + rimuove anche il JDK portabile
.PHONY: clean-all
clean-all: clean
	@rm -rf "$(JDK_DIR)"
	@echo ">> rimosso anche il JDK locale."

## env: stampa l'ambiente java in uso
.PHONY: env
env:
	@echo "JAVA_HOME = $(JAVA_HOME)"
	@[ -x "$(JAVA)" ] && "$(JAVA)" -version || echo "(nessun jdk: lancia 'make setup')"

## publish: build + pubblica su Modrinth e come release GitHub (ARGS="--dry-run")
.PHONY: publish
publish: build
	@python3 tools/publish.py $(ARGS)

## live-server: server vanilla per i test live (scarica il jar della versione del branch)
.PHONY: live-server
live-server: setup
	@uv run tools/live/server.py $(ARGS)

## live-client: il client con la mod, da sorgente, entra nel server di test come Bea (ARGS="--baritone jar --mode plan")
.PHONY: live-client
live-client: setup $(BARITONE_JAR)
	@uv run tools/live/client.py $(ARGS)

## live-proxy: un proxy TCP con ping tra client e server (ARGS="--delay 200"; il client con ARGS="--server 127.0.0.1:25566")
.PHONY: live-proxy
live-proxy:
	@uv run tools/live/proxy.py $(ARGS)

## live-test: gli scenari live, mod contro mondo (ARGS="--only place,mine")
.PHONY: live-test
live-test:
	@uv run tools/live/scenarios.py $(ARGS)

## live-brain: gli scenari visti dal client di projectBEA (BEA=../projectBEA)
.PHONY: live-brain
live-brain:
	@cd "$(or $(BEA),../projectBEA)" && uv run python "$(CURDIR)/tools/live/brain.py" $(ARGS)
