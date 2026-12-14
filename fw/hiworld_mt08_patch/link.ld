MEMORY { PATCH (rx) : ORIGIN = 0x08007580, LENGTH = 0x1000 }
SECTIONS {
  .text : { KEEP(*(.text.hooks)) *(.text*) *(.rodata*) } > PATCH
  /DISCARD/ : { *(.data*) *(.bss*) *(COMMON) *(.ARM.*) *(.comment) }
}
