# uint64_t direkt(struct auftrag *a) – löst einen Systemaufruf selbst aus, so wie es geschützte Spiele tun, statt über ntdll zu gehen.
# struct auftrag { num, schief, arg[14], ret, stapel[6], rcx, r11, rspdiff; }
.text
.globl direkt
direkt:
    push %rbp
    push %rbx
    push %rsi
    push %rdi
    push %r12
    push %r13
    push %r14
    push %r15
    mov %rsp, %rbp
    mov %rcx, %rbx
    sub $0x300, %rsp
    and $-16, %rsp
    sub 8(%rbx), %rsp
    movabs $0x1111111111111111, %rax
    mov %rax, 0(%rsp)
    movabs $0x2222222222222222, %rax
    mov %rax, 8(%rsp)
    movabs $0x3333333333333333, %rax
    mov %rax, 0x10(%rsp)
    movabs $0x4444444444444444, %rax
    mov %rax, 0x18(%rsp)
    movabs $0x5555555555555555, %rax
    mov %rax, 0x20(%rsp)
    .set i, 0
    .rept 10
    mov 48+8*i(%rbx), %rax
    mov %rax, 0x28+8*i(%rsp)
    .set i, i+1
    .endr
    mov 16(%rbx), %r10
    mov 24(%rbx), %rdx
    mov 32(%rbx), %r8
    mov 40(%rbx), %r9
    mov (%rbx), %rax
    mov %rsp, %r12
    syscall
    mov %rax, 128(%rbx)
    mov %rcx, 184(%rbx)
    mov %r11, 192(%rbx)
    mov %rsp, %rax
    sub %r12, %rax
    mov %rax, 200(%rbx)
    .set i, 0
    .rept 6
    mov 8*i(%r12), %rax
    mov %rax, 136+8*i(%rbx)
    .set i, i+1
    .endr
    mov 128(%rbx), %rax
    mov %rbp, %rsp
    pop %r15
    pop %r14
    pop %r13
    pop %r12
    pop %rdi
    pop %rsi
    pop %rbx
    pop %rbp
    ret

# Dasselbe ohne Marken und Prüfung, für die Geschwindigkeit. rcx = auftrag
.globl schnell
schnell:
    push %rbp
    push %rbx
    push %r12
    mov %rsp, %rbp
    mov %rcx, %rbx
    sub $0x100, %rsp
    and $-16, %rsp
    sub 8(%rbx), %rsp
    .set i, 0
    .rept 10
    mov 48+8*i(%rbx), %rax
    mov %rax, 0x28+8*i(%rsp)
    .set i, i+1
    .endr
    mov 16(%rbx), %r10
    mov 24(%rbx), %rdx
    mov 32(%rbx), %r8
    mov 40(%rbx), %r9
    mov (%rbx), %rax
    syscall
    mov %rbp, %rsp
    pop %r12
    pop %rbx
    pop %rbp
    ret

# Ein eigener Abschnitt, der wie bei geschützten Spielen ausführbar und beschreibbar ist
.section .schutz,"wx"
.globl platzhalter
.balign 4096
platzhalter:                # mov $0xDEADBEEF, %eax ; ret – die vier Bytes kommen erst beim Start
    .byte 0xb8
.globl luecke
luecke:
    .byte 0xef, 0xbe, 0xad, 0xde
    ret
    .balign 4096
.globl daneben
daneben:                    # Code und Daten auf derselben Seite
    mov $7, %eax
    ret
    .balign 64
.globl daten
daten:
    .zero 1024
    .balign 4096
.globl gross
gross:
    .zero 4194304
