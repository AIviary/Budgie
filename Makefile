SHELL := /bin/bash

-include .env
PHONE_HOST ?= pixel-5
SSH_PORT   ?= 8022
APK        := app/build/outputs/apk/debug/app-debug.apk

# The desktop (Linux x64) JNI build of sherpa-onnx v1.13.8, for make integration-test.
SHERPA_VERSION      := 1.13.8
SHERPA_LINUX_SHA256 := f18bf581b408d8c28539c1b28899b4d4811faebb74eede08db21fd6e9243e346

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
SHERPA_LINUX_JNI := build/sherpa-onnx-v$(SHERPA_VERSION)-linux-x64-jni/lib

.PHONY: build test integration-test install adb-install push-model jni-libs clean

## Build the app. Gradle extracts ONNX Runtime 1.28.0 from Maven Central.
build:
	./gradlew assembleDebug
	@echo "APK: $(APK)"

test:
	./gradlew testDebugUnitTest

## Load every catalog model through the real JNI and transcribe a WAV (Linux x64).
## Usage: make integration-test MODELS=/dir/with/one/subdir/per/model WAV=/path/en.wav [WAV_DE=/path/de.wav]
integration-test: $(SHERPA_LINUX_JNI)
	@test -n "$(MODELS)" -a -n "$(WAV)" || (echo "Usage: make integration-test MODELS=... WAV=..." && exit 1)
	set -o pipefail; SHERPA_JNI_DIR=$(abspath $(SHERPA_LINUX_JNI)) LD_LIBRARY_PATH=$(abspath $(SHERPA_LINUX_JNI)) \
	PHONE_WHISPER_MODELS_DIR=$(abspath $(MODELS)) PHONE_WHISPER_TEST_WAV=$(abspath $(WAV)) \
	$(if $(WAV_DE),PHONE_WHISPER_TEST_WAV_DE=$(abspath $(WAV_DE))) \
	./gradlew testDebugUnitTest --tests '*LocalTranscriberIntegrationTest*' --rerun -i | grep -E '^ *(Parakeet|Whisper|Moonshine|Trimmed)|BUILD|FAIL|Assertion'

$(SHERPA_LINUX_JNI):
	mkdir -p build
	curl -fSL -o build/linux-jni.tar.bz2 https://github.com/k2-fsa/sherpa-onnx/releases/download/v$(SHERPA_VERSION)/sherpa-onnx-v$(SHERPA_VERSION)-linux-x64-jni.tar.bz2
	echo "$(SHERPA_LINUX_SHA256)  build/linux-jni.tar.bz2" | shasum -a 256 -c -
	tar xjf build/linux-jni.tar.bz2 -C build

install: build
	scp -P $(SSH_PORT) $(APK) $(PHONE_HOST):~/storage/downloads/budgie.apk
	ssh -p $(SSH_PORT) $(PHONE_HOST) "termux-open ~/storage/downloads/budgie.apk"
	@echo "APK sent — approve install on phone"

adb-install: build
	$(ADB) install -r $(APK)

## Alias kept for scripts that called the old native-library target.
jni-libs: build

## Push a model to the phone's internal storage (usage: make push-model MODEL=/path/to/model-dir)
push-model:
	@test -n "$(MODEL)" || (echo "Usage: make push-model MODEL=/path/to/model-dir" && exit 1)
	$(ADB) push $(MODEL)/ /data/local/tmp/$(notdir $(MODEL))/
	$(ADB) shell "run-as io.github.oorgalorg.budgie mkdir -p files/models/$(notdir $(MODEL))"
	@for f in $$(ls $(MODEL)/*.onnx $(MODEL)/*.ort $(MODEL)/*.txt 2>/dev/null); do \
		echo "  copying $$(basename $$f)..."; \
		$(ADB) shell "run-as io.github.oorgalorg.budgie cp /data/local/tmp/$(notdir $(MODEL))/$$(basename $$f) files/models/$(notdir $(MODEL))/$$(basename $$f)"; \
	done
	@# Marks the folder complete, as an install from the app does.
	$(ADB) shell "run-as io.github.oorgalorg.budgie touch files/models/$(notdir $(MODEL))/.installed"
	@echo "Model pushed: $(notdir $(MODEL))"

clean:
	./gradlew clean
