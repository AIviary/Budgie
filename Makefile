SHELL := /bin/bash

# Local settings (git-ignored; see .env.example), read first so they reach every variable below,
# JAVA_HOME and ANDROID_HOME included.
-include .env

APK        := app/build/outputs/apk/foss/debug/app-foss-debug.apk

# The desktop (Linux x64) JNI build of sherpa-onnx v2.0.4, for make integration-test.
SHERPA_VERSION      := 2.0.4
SHERPA_LINUX_SHA256 := d255f68767dcf16e39fda1b7608b2848f420502e494130ce76f99793b74657de

# Defaults for macOS/Homebrew; elsewhere set JAVA_HOME/ANDROID_HOME (or local.properties) yourself.
ifeq ($(shell uname),Darwin)
JAVA_HOME    ?= /opt/homebrew/opt/openjdk@17/libexec/openjdk.jdk/Contents/Home
ANDROID_HOME ?= $(HOME)/Library/Android/sdk
endif
ifneq ($(JAVA_HOME),)
export JAVA_HOME
export PATH := $(JAVA_HOME)/bin:$(PATH)
endif
ifneq ($(ANDROID_HOME),)
export ANDROID_HOME
endif
ADB := $(if $(ANDROID_HOME),$(ANDROID_HOME)/platform-tools/adb,adb)

# Desktop JNI build of the same sherpa-onnx version, for the integration test.
SHERPA_LINUX_NAME := sherpa-onnx-v$(SHERPA_VERSION)-linux-x64-jni
SHERPA_LINUX_JNI  := build/$(SHERPA_LINUX_NAME)/lib

.PHONY: build build-lab test integration-test install adb-install push-model clean

## Build the foss debug app. Gradle extracts ONNX Runtime 1.32.0 from Maven Central.
build:
	./gradlew assembleFossDebug
	@echo "APK: $(APK)"

## Budgie Lab, the developer build that saves dictations (docs/lab.md).
build-lab:
	./gradlew assembleLabDebug
	@echo "APK: app/build/outputs/apk/lab/debug/app-lab-debug.apk"

test:
	./gradlew testFossDebugUnitTest testPlayDebugUnitTest testLabDebugUnitTest

## Load every catalog model through the real JNI and transcribe a WAV (Linux x64).
## Usage: make integration-test MODELS=/dir/with/one/subdir/per/model WAV=/path/en.wav [WAV_DE=/path/de.wav] [WAVS_SENSE_VOICE=/dir] [DOWNLOAD=1]
## DOWNLOAD=1 also downloads Moonshine Tiny and Parakeet 110M for real, with one cut connection each (about 230 MB).
integration-test:
	@test -n "$(MODELS)" -a -n "$(WAV)" || (echo "Usage: make integration-test MODELS=... WAV=..." && exit 1)
	@# Not a prerequisite, so that the usage check above comes before the download.
	@$(MAKE) --no-print-directory $(SHERPA_LINUX_JNI)
	set -o pipefail; SHERPA_JNI_DIR=$(abspath $(SHERPA_LINUX_JNI)) LD_LIBRARY_PATH=$(abspath $(SHERPA_LINUX_JNI)) \
	BUDGIE_MODELS_DIR=$(abspath $(MODELS)) BUDGIE_TEST_WAV=$(abspath $(WAV)) \
	$(if $(WAV_DE),BUDGIE_TEST_WAV_DE=$(abspath $(WAV_DE))) $(if $(WAVS_SENSE_VOICE),BUDGIE_TEST_WAVS_SENSE_VOICE=$(abspath $(WAVS_SENSE_VOICE))) $(if $(filter 1,$(DOWNLOAD)),BUDGIE_TEST_DOWNLOAD=1) \
	./gradlew testFossDebugUnitTest --tests '*LocalTranscriberIntegrationTest*' --rerun -i | grep -E '^ *(Parakeet|Whisper|Moonshine|SenseVoice|Canary|Qwen|Trimmed)|BUILD|FAIL|Assertion'

# Unpacked into a temporary folder and renamed when complete, so an interrupted run is repeated.
$(SHERPA_LINUX_JNI):
	mkdir -p build
	@if [ -f build/linux-jni.tar.bz2 ] && echo "$(SHERPA_LINUX_SHA256)  build/linux-jni.tar.bz2" | sha256sum -c --status; then \
		echo "Using cached build/linux-jni.tar.bz2"; \
	else \
		curl -fSL -o build/linux-jni.tar.bz2 https://github.com/k2-fsa/sherpa-onnx/releases/download/v$(SHERPA_VERSION)/$(SHERPA_LINUX_NAME).tar.bz2; \
	fi
	echo "$(SHERPA_LINUX_SHA256)  build/linux-jni.tar.bz2" | sha256sum -c -
	rm -rf build/linux-jni.tmp build/$(SHERPA_LINUX_NAME)
	mkdir build/linux-jni.tmp
	tar xjf build/linux-jni.tar.bz2 -C build/linux-jni.tmp
	mv build/linux-jni.tmp/$(SHERPA_LINUX_NAME) build/$(SHERPA_LINUX_NAME)
	rmdir build/linux-jni.tmp

## Build, copy the APK to a phone running Termux (sshd) and open it there: Android then asks to
## install it. Run termux-setup-storage on the phone once. PHONE_HOST has no default.
SSH_PORT ?= 8022

# Checked before anything is built.
ifneq ($(filter install,$(MAKECMDGOALS)),)
ifeq ($(strip $(PHONE_HOST)),)
$(error Set PHONE_HOST in .env (see .env.example), or run make install PHONE_HOST=<host>)
endif
endif

install: build
	@# A relative remote path starts in the Termux home, where storage/ links to the shared storage.
	scp -P $(SSH_PORT) $(APK) $(PHONE_HOST):storage/downloads/budgie.apk
	ssh -p $(SSH_PORT) $(PHONE_HOST) "termux-open ~/storage/downloads/budgie.apk"
	@echo "Sent to $(PHONE_HOST): confirm the install on the phone."

adb-install: build
	$(ADB) install -r $(APK)

## Push a model to the phone's internal storage (usage: make push-model MODEL=/path/to/model-dir)
# MODEL without a trailing slash, and the folder name the phone gets.
MODEL_DIR  := $(patsubst %/,%,$(MODEL))
MODEL_NAME := $(notdir $(MODEL_DIR))

push-model:
	@test -n "$(MODEL_NAME)" -a "$(MODEL_NAME)" != "." -a "$(MODEL_NAME)" != ".." \
		|| (echo "Usage: make push-model MODEL=/path/to/model-dir" && exit 1)
	@# One shell, so the copy in /data/local/tmp is deleted however the recipe ends. It is also
	@# deleted first: adb push into a folder that exists would nest the model one level deeper.
	@# The last step marks the folder complete, as an install from the app does.
	@set -e; tmp='/data/local/tmp/$(MODEL_NAME)'; dest='files/models/$(MODEL_NAME)'; \
	trap '$(ADB) shell "rm -rf \"$$tmp\""' EXIT; \
	$(ADB) shell "rm -rf \"$$tmp\""; \
	$(ADB) push '$(MODEL_DIR)/' "$$tmp/"; \
	$(ADB) shell "run-as io.github.oorgalorg.budgie mkdir -p \"$$dest\""; \
	for f in '$(MODEL_DIR)'/*.onnx '$(MODEL_DIR)'/*.ort '$(MODEL_DIR)'/*.txt '$(MODEL_DIR)'/tokenizer; do \
		[ -e "$$f" ] || continue; \
		name=$$(basename "$$f"); \
		echo "  copying $$name..."; \
		$(ADB) shell "run-as io.github.oorgalorg.budgie cp -r \"$$tmp/$$name\" \"$$dest/$$name\"" < /dev/null; \
	done; \
	$(ADB) shell "run-as io.github.oorgalorg.budgie touch \"$$dest/.installed\""
	@echo "Model pushed: $(MODEL_NAME)"

clean:
	./gradlew clean
	rm -rf build app/.cxx
