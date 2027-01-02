# Code, der sich im Laufen selbst ändert, auf alle Arten, die Packer und Kopierschutz benutzen. Alles liegt in einem beschreibbaren Codeabschnitt.
.section .schutz,"wx"
.balign 4096
# ecx = Wert, der gleich im nächsten Befehl stehen soll. Ergebnis ist dieser Wert
.globl gleich1
gleich1:
    mov %ecx, 1f+1(%rip)
1:  .byte 0xb8, 0x11, 0x11, 0x11, 0x11      # mov $x, %eax
    ret
    .balign 64
# dasselbe, und der Übertrag muss dabei erhalten bleiben: Ergebnis ist der Wert + 1
.globl gleich2
gleich2:
    mov $0, %eax
    stc
    mov %ecx, 1f+1(%rip)
1:  .byte 0x15, 0x11, 0x11, 0x11, 0x11      # adc $x, %eax
    ret
    .balign 64
# rcx = fünf Bytes, die als nächster Befehl laufen sollen
.globl gleich3
gleich3:
    push %rsi
    push %rdi
    mov %rcx, %rsi
    lea 1f(%rip), %rdi
    mov $5, %ecx
    cld
    rep movsb
1:  .byte 0xb8, 0x11, 0x11, 0x11, 0x11
    pop %rdi
    pop %rsi
    ret
    .balign 64
# ecx = Wert, rdx = double: 1 + pi, auch wenn sich dazwischen der Code ändert
.globl gleich4
gleich4:
    fld1
    fldpi
    mov %ecx, 1f+1(%rip)
1:  .byte 0xb8, 0x11, 0x11, 0x11, 0x11
    faddp
    fstpl (%rdx)
    ret
    .balign 64
# ecx = Wert, rdx = vier floats, die in xmm0 und ymm-losen Registern über die Änderung hinweg leben
.globl gleich5
gleich5:
    movups (%rdx), %xmm0
    movups (%rdx), %xmm5
    mov %ecx, 1f+1(%rip)
1:  .byte 0xb8, 0x11, 0x11, 0x11, 0x11
    addps %xmm5, %xmm0
    movups %xmm0, (%rdx)
    ret
    .balign 64
# ecx = Runden: Die Schleife erhöht jedes Mal die Zahl in ihrem eigenen ersten Befehl. Ergebnis 1 + 2 + ... + n
.globl gleich6
gleich6:
    xor %eax, %eax
1:  .byte 0x83, 0xc0, 0x01                  # add $1, %eax
    incb 1b+2(%rip)
    dec %ecx
    jnz 1b
    movb $1, 1b+2(%rip)
    ret
    .balign 64
# ecx = 0: am Platzhalter vorbei, 1: hindurch. Vor dem Reparieren stehen dort ungültige Befehle
.globl gleich7, platz7
gleich7:
    test %ecx, %ecx
    jz 2f
    jmp platz7
    .balign 16
platz7:
    .byte 0x2f, 0xc5, 0xdf, 0x55
    ret
2:  mov $5, %eax
    ret
    .balign 64
# ecx = Wert: ruft ein Stück auf, das den Befehl hinter dem Aufruf ändert
.globl gleich8
gleich8:
    call 3f
1:  .byte 0xb8, 0x11, 0x11, 0x11, 0x11
    ret
    .balign 16
3:  mov %ecx, 1b+1(%rip)
    ret
    .balign 64
# ecx = Wert: ändert einen Befehl weiter hinten, dazwischen liegen Sprünge
.globl gleich9
gleich9:
    mov %ecx, 1f+1(%rip)
    test %ecx, %ecx
    js 2f
    jmp 2f
    .balign 16
2:  nop
    jmp 1f
    .balign 16
1:  .byte 0xb8, 0x11, 0x11, 0x11, 0x11
    ret
    .balign 4096
# eine eigene Seite für die Versuche mit dem Seitenschutz
.globl geschuetzt
geschuetzt:
    mov $9, %eax
    ret
    .balign 4096

# Gewöhnlicher Code in einem Abschnitt, den erst das Programm selbst vorübergehend beschreibbar macht
.section .rein,"xr"
.balign 4096
.globl rein, reindaten
rein:
    .byte 0xb8, 0x11, 0x11, 0x11, 0x11
    ret
    .balign 64
reindaten:
    .zero 64
    .balign 4096
