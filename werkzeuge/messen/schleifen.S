# Schleifen, wie sie in verschleiertem Code stehen: viele Umwege über Stapel und Register, je rund 110 Bytes. Selbst ausgedacht, aus keinem Spiel.
.intel_syntax noprefix

# rcx = 1024 Zahlen, rdx = Runden, r8 = so schief liegt der Stapel
.macro SCHLEIFE name, tausch, fahnen
.globl \name
    .balign 64
\name:
    push rbx
    push rsi
    push rdi
    push r12
    push r13
    push r14
    push r15
    push rbp
    mov rbp, rsp
    sub rsp, 512
    and rsp, -64
    sub rsp, r8
    mov rsi, rcx
    mov r11, rdx
    xor edx, edx
    movabs r9, 0x123456789abcdef
    movabs r10, 0x9E3779B97F4A7C15
    .balign 16
1:  lea rdi, [rsp]
    push rax
    sub rdi, 0x5690e92a
    mov r15, rdi
    lea r8, [r15+0x5690e92a]
    mov [r8-0x20], rdx
    mov rax, rdx
    and eax, 1023
    mov rax, [rsi+rax*8]
    xor rax, r9
    add r9, rax
    rol r9, 13
    mov [r8-0x28], rax
    imul rax, r10
    add rax, [r8-0x28]
    xor r9, rax
    mov rdx, [r8-0x20]
.if \fahnen
    pushfq
    add rax, r9
    popfq
.endif
.if \tausch
    xchg [r8-0x30], rdx
    xchg [r8-0x30], rdx
.endif
    sub rdx, -1
    pop rax
    cmp rdx, r11
    jne 1b
    mov rax, r9
    mov rsp, rbp
    pop rbp
    pop r15
    pop r14
    pop r13
    pop r12
    pop rdi
    pop rsi
    pop rbx
    ret
.endm

.text
SCHLEIFE schleife, 0, 0
SCHLEIFE schleife_tausch, 1, 0
SCHLEIFE schleife_fahnen, 0, 1
.section .schutz,"wx"
.balign 4096
SCHLEIFE schleife_g, 0, 0
SCHLEIFE schleife_tausch_g, 1, 0
SCHLEIFE schleife_fahnen_g, 0, 1
.balign 4096
