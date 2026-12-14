# Pajero Box patch for Hiworld MT08 (H1H2MT083A-250722). Output: build/pjb-mt08.iap (+ patched image .bin)
TC      ?= $(HOME)/.platformio/packages/toolchain-gccarmnoneeabi/bin/arm-none-eabi-
STOCK   ?= $(HOME)/Downloads/3416-H1H2MT083A-250722.iap
PY      ?= python3
CFLAGS  = -mcpu=cortex-m3 -mthumb -Os -ffreestanding -fno-builtin -nostdlib -Wall -Wextra -Werror \
          -ffunction-sections -fno-common $(CFLAGS_EXTRA)
B = build
PATCH_VER ?= 5
CAP     ?= 45
# shown by Teyes as the canbox version: model prefix kept, date replaced by patch version + volume cap
VERSION ?= H1H2MT083A-PJ$(PATCH_VER)-$(CAP)

all: $(B)/pjb-mt08.iap

# the same patch with a hard volume cap of 30 for the first test in the car -> build-cap30/pjb-mt08.iap
cap30:
	$(MAKE) B=build-cap30 CAP=30 CFLAGS_EXTRA="-DPATCH_MAX_VOL=30 $(CFLAGS_EXTRA)"

$(B)/patch.elf: patch.c hooks.S link.ld | $(B)
	$(TC)gcc $(CFLAGS) -T link.ld -Wl,--gc-sections -Wl,-e,hook_rx -o $@ hooks.S patch.c
	@$(TC)size $@

$(B)/patch.bin: $(B)/patch.elf
	$(TC)objcopy -O binary $< $@
	$(TC)nm $< > $(B)/patch.sym
	$(TC)objdump -d $< > $(B)/patch.lst

$(B)/pjb-mt08.iap: $(B)/patch.bin patch.py FORCE
	$(PY) -I patch.py $(STOCK) $< $@ --bin $(B)/pjb-mt08-image.bin --version $(VERSION)

$(B):
	mkdir -p $@

clean:
	rm -rf build build-cap30
.PHONY: all clean cap30

FORCE:
.PHONY: FORCE
