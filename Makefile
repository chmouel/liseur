SHELL := /bin/bash

GRADLE := ./gradlew
SDK_DIR := $(or $(ANDROID_SDK_ROOT),$(ANDROID_HOME),$(shell sed -n 's/^sdk\.dir=//p' local.properties))
ADB ?= $(if $(wildcard $(SDK_DIR)/platform-tools/adb),$(SDK_DIR)/platform-tools/adb,adb)
EMULATOR ?= $(if $(wildcard $(SDK_DIR)/emulator/emulator),$(SDK_DIR)/emulator/emulator,emulator)
SCRCPY ?= scrcpy
AVD ?= liseur_phone_api36
SERIAL ?= emulator-5554
# Tab-separated: a wireless serial can hold spaces, as in "adb-… (2)._adb-tls-connect._tcp".
PHONE ?= $(shell $(ADB) devices 2>/dev/null | grep -v emulator | awk -F'\t' 'NR>1 && $$2=="device" {print $$1; exit}')
LOCALE ?=
ADB_TARGET := -s $(SERIAL)
ADB_PHONE_TARGET := -s '$(PHONE)'
PACKAGE := com.chmouel.liseur
ACTIVITY := $(PACKAGE)/.MainActivity
# Which build the device targets install. `play` carries Gemini read-aloud
# and is what the developer runs; FLAVOR=foss installs the F-Droid build.
FLAVOR ?= play
FLAVOR_TASK := $(shell printf '%s' '$(FLAVOR)' | awk '{ print toupper(substr($$0, 1, 1)) substr($$0, 2) }')
DEBUG_APK := app/build/outputs/apk/$(FLAVOR)/debug/app-$(FLAVOR)-debug.apk

# The side-by-side build, for trying a change on a phone that already has
# the real app on it. The component name is spelled out rather than
# abbreviated to `.MainActivity`, because that shorthand is relative to
# the application id and the dev build's no longer matches the namespace
# the class lives in.
DEV_PACKAGE := $(PACKAGE).dev
DEV_ACTIVITY := $(DEV_PACKAGE)/$(PACKAGE).MainActivity
DEV_APK := app/build/outputs/apk/$(FLAVOR)/dev/app-$(FLAVOR)-dev.apk
DEV_OPTIMIZED_APK := app/build/outputs/apk/$(FLAVOR)/devOptimized/app-$(FLAVOR)-devOptimized.apk

.PHONY: help build build-all debug release release-apk nightly bundle test test-fast lint check verify-release-tools verify-fdroid-tags e2e ai-stub clean emulator stop shutdown install run run-bg reset locale screenshots screenshots-stale promo-video promo-clips icon feature-graphic store-status dev dev-phone dev-install dev-run dev-optimized dev-optimized-install dev-optimized-run dev-reset dev-clear dev-uninstall dev-logcat dev-locale

help:
	@printf '%s\n' \
		'make build             Build the debug APK of FLAVOR' \
		'make release VERSION=patch|minor  Publish a release on GitHub' \
		'make release-apk       Build the F-Droid/GitHub release APK (foss)' \
		'make nightly           Launch the nightly workflow and watch it run' \
		'make bundle            Build the release AAB for Google Play' \
		'make test              Run JVM unit tests' \
		'make test-fast         Run shared and Play unit tests once' \
		'make lint              Run Android Lint' \
		'make check             Run tests, lint, and debug builds of both flavors' \
		'make verify-release-tools Check release tag and retention policies' \
		'make verify-fdroid-tags Check the F-Droid release-tag policy' \
		'make e2e               Run the device scenarios in tests/' \
		'make ai-stub           Run a fake AI translation/speech server that logs requests (PORT=8765)' \
		'make emulator          Start the configured Android emulator' \
		'make stop              Stop the configured Android emulator' \
		'make shutdown          Shut down the configured Android emulator' \
		'make install           Build and install the debug APK' \
		'make run               Start the emulator, install, launch, and show it with scrcpy' \
		'make run-bg            Start the emulator, install, and launch without scrcpy' \
		'make reset             Reinstall the app, wipe its storage, and reseed a demo library' \
		'make locale            Show or set app locale with LOCALE=xx (e.g. fr, de, es, it, ru, zh-Hans, cs, pt-BR)' \
		'make clean             Remove build outputs' \
		'make dev               Build the side-by-side APK ($(DEV_PACKAGE))' \
		'make dev-install       Build and install it beside the real app' \
		'make dev-run           Install it and launch it' \
		'make dev-optimized     Build the small R8-shrunk side-by-side APK ($(DEV_PACKAGE))' \
		'make dev-optimized-install Build and install the optimized dev APK' \
		'make dev-optimized-run Install and launch the optimized dev APK' \
		'make dev-reset         Reinstall it from scratch, wiping its storage' \
		'make dev-clear         Wipe its data and backup, keeping it installed' \
		'make dev-uninstall     Remove it' \
		'make dev-logcat        Tail its logs' \
		'make dev-locale        Show or set dev app locale with LOCALE=xx' \
		'make screenshots       Capture the UI screenshots' \
		'make screenshots-stale List the screenshots older than app/src/main (STRICT=1 to fail)' \
		'make promo-clips       Capture emulator footage (SERIAL=emulator-...)' \
		'make promo-video       Render the promo (PROMO_ARGS="--stills --silent" for review)' \
		'make icon              Regenerate the brand assets from docs/brand' \
		'make feature-graphic   Render the localized store feature graphics' \
		'make store-status      Show each store, plus Play crashes (DAYS=7)' \
		'' \
		'Variables: AVD=liseur_phone_api36 SERIAL=... LOCALE=... FLAVOR=play|foss'

build debug:
	$(GRADLE) assemble$(FLAVOR_TASK)Debug

build-all:
	$(GRADLE) assembleFossDebug assemblePlayDebug

release:
	@test '$(VERSION)' = patch -o '$(VERSION)' = minor || { printf 'Set VERSION to patch or minor.\n' >&2; exit 1; }
	@gh workflow run cut-release.yml -f version='$(VERSION)'

release-apk:
	$(GRADLE) assembleFossRelease

nightly:
	@set -euo pipefail; \
	prior=$$(gh run list --workflow nightly.yml --limit 1 --json databaseId --jq '.[0].databaseId // 0'); \
	gh workflow run nightly.yml -f force=true; \
	run=''; \
	for _ in 1 2 3 4 5 6 7 8 9 10; do \
		run=$$(gh run list --workflow nightly.yml --limit 1 --json databaseId --jq '.[0].databaseId // 0'); \
		[ "$$run" != "$$prior" ] && break; \
		run=''; sleep 2; \
	done; \
	if [ -z "$$run" ]; then \
		printf 'Dispatched; find it with: gh run list --workflow nightly.yml\n'; \
		exit 0; \
	fi; \
	printf 'Run %s\n' "$$run"; \
	gh run watch "$$run"

# Google Play only. F-Droid and the GitHub release both build the foss
# APK above, so this target is additive and nothing else depends on it.
bundle:
	$(GRADLE) bundlePlayRelease

test:
	$(GRADLE) testFossDebugUnitTest testPlayDebugUnitTest

test-fast:
	$(GRADLE) testPlayDebugUnitTest

lint:
	$(GRADLE) lintFossDebug lintPlayDebug

check: test lint build-all verify-release-tools

verify-release-tools: verify-fdroid-tags
	hack/test-release-allocation
	hack/test-prepare-ci-release
	hack/test-prune-prereleases
	hack/test-release-apk-verification
	hack/test-store-images
	hack/test-ai-stub
	hack/test-openai-voices

verify-fdroid-tags:
	hack/test-fdroid-tags

# The device scenarios in tests/. Deliberately not part of check: they
# need a device with a debug build and a seeded library, which a CI
# checkout does not have.
e2e:
	tests/run-all $(if $(SERIAL),-s $(SERIAL))

# Reached from an emulator at http://10.0.2.2:$(PORT)/v1. See DEVELOPER.md.
ai-stub:
	hack/ai-stub --port $(or $(PORT),8765)

clean:
	$(GRADLE) clean

emulator:
	@command -v $(EMULATOR) >/dev/null || { printf 'error: emulator is not installed\n' >&2; exit 1; }
	@$(EMULATOR) -list-avds | grep -Fxq '$(AVD)' || { printf 'error: AVD not found: $(AVD)\n' >&2; exit 1; }
	@if $(ADB) $(ADB_TARGET) get-state >/dev/null 2>&1; then \
		printf 'An emulator is already connected%s.\n' "$(if $(SERIAL), as $(SERIAL),)"; \
	else \
		printf 'Starting AVD %s.\n' '$(AVD)'; \
		$(EMULATOR) @$(AVD) -no-window >/tmp/liseur-emulator.log 2>&1 & \
	fi

stop:
	@$(ADB) $(ADB_TARGET) emu kill 2>/dev/null || true

shutdown: stop

install: build
	$(ADB) $(ADB_TARGET) install -r '$(DEBUG_APK)'

run-bg: emulator build
	@$(ADB) $(ADB_TARGET) wait-for-device
	@printf 'Waiting for Android to finish booting.\n'
	@until [ "$$($(ADB) $(ADB_TARGET) shell getprop sys.boot_completed 2>/dev/null | tr -d '\r')" = 1 ]; do sleep 1; done
	$(ADB) $(ADB_TARGET) install -r '$(DEBUG_APK)'
	@if [ -n "$(LOCALE)" ]; then \
		$(ADB) $(ADB_TARGET) shell cmd locale set-app-locales '$(PACKAGE)' --locales '$(LOCALE)'; \
	fi
	$(ADB) $(ADB_TARGET) shell am start -n '$(ACTIVITY)'

run: run-bg
	@command -v $(SCRCPY) >/dev/null || { printf 'error: scrcpy is not installed\n' >&2; exit 1; }
	$(SCRCPY) -s '$(SERIAL)'

reset: run-bg
	./hack/reset-books -s $(SERIAL)

locale:
	@loc='$(LOCALE)'; \
	code=''; \
	if [ -z "$$loc" ] && command -v gum >/dev/null 2>&1 && [ -t 0 ] && [ -t 1 ]; then \
		choice=$$(gum choose --header="Choose locale for $(PACKAGE):" \
			"cs  (Čeština)" \
			"de  (Deutsch)" \
			"en  (English)" \
			"es  (Español)" \
			"fr  (Français)" \
			"it  (Italiano)" \
			"pt-BR  (Português do Brasil)" \
			"ru  (Русский)" \
			"zh-Hans  (简体中文)" \
			"reset (System default)"); \
		[ -n "$$choice" ] || exit 0; \
		code=$$(printf '%s' "$$choice" | awk '{print $$1}'); \
		if [ "$$code" = "reset" ]; then loc=""; else loc="$$code"; fi; \
	fi; \
	if [ -n "$$loc" ] || [ "$$code" = "reset" ]; then \
		$(ADB) $(ADB_TARGET) shell cmd locale set-app-locales '$(PACKAGE)' --locales "$$loc"; \
		printf 'Locale for %s set to: %s\n' '$(PACKAGE)' "$${loc:-(system default)}"; \
	else \
		$(ADB) $(ADB_TARGET) shell cmd locale get-app-locales '$(PACKAGE)'; \
	fi

# The side-by-side build. Everything above installs over whatever carries
# the production package name, which on a phone is somebody's library; the
# targets below carry their own package name and cannot reach it. The
# device is chosen with PHONE=, which defaults to the first attached
# physical device. They run only on a physical device: with none attached,
# or with PHONE= naming an emulator, they fail rather than fall back.
dev:
	$(GRADLE) assemble$(FLAVOR_TASK)Dev
	@printf '%s\n' '$(DEV_APK)'

dev-phone:
	@case '$(PHONE)' in \
		'') printf 'error: no physical device attached; the dev targets do not run on an emulator\n' >&2; exit 1 ;; \
		emulator-*) printf 'error: PHONE=%s is an emulator; the dev targets run only on a physical device\n' '$(PHONE)' >&2; exit 1 ;; \
	esac

dev-install: dev-phone dev
	$(ADB) $(ADB_PHONE_TARGET) install -r '$(DEV_APK)'

dev-run: dev-install
	@if [ -n "$(LOCALE)" ]; then \
		$(ADB) $(ADB_PHONE_TARGET) shell cmd locale set-app-locales '$(DEV_PACKAGE)' --locales '$(LOCALE)'; \
	fi
	$(ADB) $(ADB_PHONE_TARGET) shell am start -n '$(DEV_ACTIVITY)'

dev-optimized:
	$(GRADLE) assemble$(FLAVOR_TASK)DevOptimized
	@printf '%s\n' '$(DEV_OPTIMIZED_APK)'

dev-optimized-install: dev-phone dev-optimized
	$(ADB) $(ADB_PHONE_TARGET) install -r '$(DEV_OPTIMIZED_APK)'

dev-optimized-run: dev-optimized-install
	@if [ -n "$(LOCALE)" ]; then \
		$(ADB) $(ADB_PHONE_TARGET) shell cmd locale set-app-locales '$(DEV_PACKAGE)' --locales '$(LOCALE)'; \
	fi
	$(ADB) $(ADB_PHONE_TARGET) shell am start -n '$(DEV_ACTIVITY)'

dev-uninstall: dev-phone
	$(ADB) $(ADB_PHONE_TARGET) uninstall '$(DEV_PACKAGE)'

dev-locale: dev-phone
	@loc='$(LOCALE)'; \
	code=''; \
	if [ -z "$$loc" ] && command -v gum >/dev/null 2>&1 && [ -t 0 ] && [ -t 1 ]; then \
		choice=$$(gum choose --header="Choose locale for $(DEV_PACKAGE):" \
			"cs  (Čeština)" \
			"de  (Deutsch)" \
			"en  (English)" \
			"es  (Español)" \
			"fr  (Français)" \
			"it  (Italiano)" \
			"pt-BR  (Português do Brasil)" \
			"ru  (Русский)" \
			"zh-Hans  (简体中文)" \
			"reset (System default)"); \
		[ -n "$$choice" ] || exit 0; \
		code=$$(printf '%s' "$$choice" | awk '{print $$1}'); \
		if [ "$$code" = "reset" ]; then loc=""; else loc="$$code"; fi; \
	fi; \
	if [ -n "$$loc" ] || [ "$$code" = "reset" ]; then \
		$(ADB) $(ADB_PHONE_TARGET) shell cmd locale set-app-locales '$(DEV_PACKAGE)' --locales "$$loc"; \
		printf 'Locale for %s set to: %s\n' '$(DEV_PACKAGE)' "$${loc:-(system default)}"; \
	else \
		$(ADB) $(ADB_PHONE_TARGET) shell cmd locale get-app-locales '$(DEV_PACKAGE)'; \
	fi

# Uninstalling is how the storage is wiped: `pm clear` needs a permission
# the adb shell does not have on every build. A package that is not there
# is nothing to remove; one that is there and refuses to go is a failure,
# since reinstalling over it would keep the data this target exists to drop.
dev-reset: dev-phone
	@if $(ADB) $(ADB_PHONE_TARGET) shell pm list packages '$(DEV_PACKAGE)' \
		| tr -d '\r' | grep -qx 'package:$(DEV_PACKAGE)'; then \
		$(ADB) $(ADB_PHONE_TARGET) uninstall '$(DEV_PACKAGE)'; \
	fi
	$(MAKE) dev-install
	$(ADB) $(ADB_PHONE_TARGET) shell am start -n '$(DEV_ACTIVITY)'

# Wipes the installed dev app back to a first launch without rebuilding:
# its storage, and its Android backup, which a later reinstall would
# otherwise restore. When `pm clear` is refused, run-as empties the data
# directory instead; the dev build is debuggable, so that always works.
dev-clear: dev-phone
	@if ! $(ADB) $(ADB_PHONE_TARGET) shell pm list packages '$(DEV_PACKAGE)' \
		| tr -d '\r' | grep -qx 'package:$(DEV_PACKAGE)'; then \
		printf '%s is not installed\n' '$(DEV_PACKAGE)'; exit 0; \
	fi; \
	$(ADB) $(ADB_PHONE_TARGET) shell am force-stop '$(DEV_PACKAGE)'; \
	if ! $(ADB) $(ADB_PHONE_TARGET) shell pm clear '$(DEV_PACKAGE)' 2>&1 | tr -d '\r' | grep -qx Success; then \
		printf 'pm clear refused; emptying the data directory with run-as\n'; \
		$(ADB) $(ADB_PHONE_TARGET) shell "run-as '$(DEV_PACKAGE)' sh -c 'find . -mindepth 1 -maxdepth 1 ! -name lib -exec rm -rf {} +'" || exit 1; \
		$(ADB) $(ADB_PHONE_TARGET) shell rm -rf '/sdcard/Android/data/$(DEV_PACKAGE)' 2>/dev/null || true; \
	fi; \
	transport=$$($(ADB) $(ADB_PHONE_TARGET) shell bmgr list transports 2>/dev/null | tr -d '\r' | sed -n 's/^ *\* *//p'); \
	if [ -n "$$transport" ]; then \
		$(ADB) $(ADB_PHONE_TARGET) shell bmgr wipe "$$transport" '$(DEV_PACKAGE)'; \
	fi; \
	printf '%s cleared\n' '$(DEV_PACKAGE)'

# Filtered by pid rather than by tag: the app logs under a dozen of them,
# and the pid is the one thing that says "this build and not the other".
dev-logcat: dev-phone
	@pid=$$($(ADB) $(ADB_PHONE_TARGET) shell pidof '$(DEV_PACKAGE)' 2>/dev/null | tr -d '\r' | awk '{print $$1}'); \
	if [ -z "$$pid" ]; then \
		printf 'error: %s is not running; start it with make dev-run\n' '$(DEV_PACKAGE)' >&2; \
		exit 1; \
	fi; \
	$(ADB) $(ADB_PHONE_TARGET) logcat --pid="$$pid"

screenshots:
	./hack/screenshots

screenshots-stale:
	./hack/screenshots-stale $(if $(STRICT),--strict)

icon:
	./hack/brand

feature-graphic:
	cd promo && npm ci && npm run setup && npm run check && npm run feature-graphic

store-status:
	./hack/store-status $(if $(DAYS),--days $(DAYS))

promo-clips:
	hack/promo-clips -s '$(SERIAL)' $(PROMO_CLIP_ARGS)

promo-video:
	cd promo && npm ci && npm run setup && npm run check && npm run render -- $(PROMO_ARGS)
