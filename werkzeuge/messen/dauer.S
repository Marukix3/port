# Dauerlauf: Ein Feld liegt so schief, dass jeder Tausch über eine Grenze von 16 Bytes reicht. Jeder Wert wird danach geprüft.
# rcx = Zustand: 0 Feld, 8 Runden, 16 erwarteter alter Wert, 24 neuer Wert, 32 gelesen, 40 steht im Speicher, 48 wo es falsch war, 56 geschaffte Runden
.intel_syntax noprefix
.macro DAUER name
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
    mov r8, [rcx]
    mov r11, [rcx+8]
    mov rsi, [rcx+16]
    mov rdi, [rcx+24]
    xor r10d, r10d
    .balign 16
1:  # 64 Bit: hinein und wieder heraus
    mov rax, rdi
    mov r9d, 1
    xchg [r8], rax
    mov rbx, [r8]
    cmp rax, rsi
    jne 9f
    cmp rbx, rdi
    jne 9f
    mov r9d, 2
    mov r12, 0
    xchg [r8+32], r12
    mov rbx, [r8+32]
    mov rax, r12
    cmp r12, rsi
    jne 9f
    test rbx, rbx
    jne 9f
    mov r9d, 3
    xchg [r8+32], r12
    mov rbx, [r8+32]
    mov rax, r12
    test r12, r12
    jne 9f
    cmp rbx, rsi
    jne 9f
    mov r9d, 4
    mov rax, rsi
    xchg [r8], rax
    mov rbx, [r8]
    cmp rax, rdi
    jne 9f
    cmp rbx, rsi
    jne 9f
    # 32 Bit: dieselbe Stelle, der Rest bleibt stehen
    mov r9d, 5
    mov r13d, 0
    xchg [r8+68], r13d
    mov ebx, [r8+68]
    mov eax, r13d
    cmp r13d, esi
    jne 9f
    test ebx, ebx
    jne 9f
    mov r9d, 6
    xchg [r8+68], r13d
    mov ebx, [r8+68]
    mov eax, r13d
    test r13d, r13d
    jne 9f
    cmp ebx, esi
    jne 9f
    # Zählen und Vergleichen
    mov r9d, 7
    mov rax, 5
    lock xadd [r8], rax
    mov rbx, [r8]
    cmp rax, rsi
    jne 9f
    lea r14, [rsi+5]
    cmp rbx, r14
    jne 9f
    mov r9d, 8
    mov rax, r14
    lock cmpxchg [r8], rsi
    mov rbx, [r8]
    jne 9f
    cmp rax, r14
    jne 9f
    cmp rbx, rsi
    jne 9f
    inc r10
    cmp r10, r11
    jne 1b
    mov [rcx+56], r10
    xor eax, eax
    jmp 2f
9:  mov [rcx+32], rax
    mov [rcx+40], rbx
    mov [rcx+48], r9
    mov [rcx+56], r10
    mov eax, 1
2:  pop r15
    pop r14
    pop r13
    pop r12
    pop rdi
    pop rsi
    pop rbx
    ret
.endm
.text
DAUER dauer
.section .schutz,"wx"
.balign 4096
DAUER dauer_g

# Ein Aufruf, der nie zurückkehrt, wie in verschleiertem Code: Ziel auf den Stapel legen, tauschen, ret. rcx = Runden
.macro UMWEG name
.globl \name
    .balign 64
\name:
    push rbx
    mov rax, rcx
    xor ebx, ebx
1:  lea rdx, [rip+2f]
    push rdx
    ret
    int3
2:  call 3f
    int3
3:  add rsp, 8
    add rbx, rax
    rol rbx, 7
    dec rax
    jne 1b
    mov rax, rbx
    pop rbx
    ret
.endm
.text
UMWEG umweg
.section .schutz,"wx"
UMWEG umweg_g
.balign 4096

# Sperrbefehle über eine Seitengrenze: rcx = wohin, rdx = Wert, r8 = Vergleichswert, r9 = Ziel für die Fahnen danach
.text
.macro KREUZ name, befehl:vararg
.globl \name, \name\()_stelle
\name:
    push rbx
    mov rax, r8
    mov rbx, 0x1234567812345678
    stc
\name\()_stelle:
    \befehl
    pushfq
    pop [r9]
    mov [r9+8], rbx
    mov [r9+16], rdx
    pop rbx
    ret
.endm
KREUZ kreuz_tausch, xchg [rcx], rdx
KREUZ kreuz_plus, lock xadd [rcx], rdx
KREUZ kreuz_wenn, lock cmpxchg [rcx], rdx
KREUZ kreuz_oder, lock or [rcx], rdx
KREUZ kreuz_tausch4, xchg [rcx], edx
KREUZ kreuz_tausch2, xchg [rcx], dx

# x87-Werte, die einen Schreibzugriff neben den Code überleben müssen. ecx = Wert, rdx = Ziel
.macro X87 name
.globl \name
    .balign 64
\name:
    fld1
    fldpi
    mov [rip+7f], ecx
    mov eax, [rip+7f]
    faddp
    add eax, 7
    fstp qword ptr [rdx]
    ret
    .balign 16
7:  .quad 0
.endm
.section .schutz,"wx"
X87 x87still
.section .normal,"wx"
.text
.globl x87normal
    .balign 64
x87normal:
    fld1
    fldpi
    mov [rsp+8], ecx
    mov eax, [rsp+8]
    faddp
    add eax, 7
    fstp qword ptr [rdx]
    ret
