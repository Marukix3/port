# Hinein in den erfundenen Code und wieder heraus, mit allen Registern. rcx = Einstieg, rdx = Zustand (16 Register, Fahnen, Platz, 16 xmm)
.intel_syntax noprefix
.data
alt_rsp: .quad 0
alt_rax: .quad 0
alt_f:   .quad 0
ziel:    .quad 0
zust:    .quad 0
.text
.globl vm_start
vm_start:
    push rbx
    push rbp
    push rsi
    push rdi
    push r12
    push r13
    push r14
    push r15
    sub rsp, 168
    movups [rsp], xmm6
    movups [rsp+16], xmm7
    movups [rsp+32], xmm8
    movups [rsp+48], xmm9
    movups [rsp+64], xmm10
    movups [rsp+80], xmm11
    movups [rsp+96], xmm12
    movups [rsp+112], xmm13
    movups [rsp+128], xmm14
    movups [rsp+144], xmm15
    mov [rip+alt_rsp], rsp
    mov [rip+ziel], rcx
    mov [rip+zust], rdx
    mov rax, rdx
    .irp n,0,1,2,3,4,5,6,7,8,9,10,11,12,13,14,15
    movups xmm\n, [rax+144+16*\n]
    .endr
    .irp n,0,1,2,3,4,5,6,7
    movq mm\n, [rax+400+8*\n]
    .endr
    mov rcx, [rax+8]
    mov rdx, [rax+16]
    mov rbx, [rax+24]
    mov rsp, [rax+32]
    mov rbp, [rax+40]
    mov rsi, [rax+48]
    mov rdi, [rax+56]
    mov r8, [rax+64]
    mov r9, [rax+72]
    mov r10, [rax+80]
    mov r11, [rax+88]
    mov r12, [rax+96]
    mov r13, [rax+104]
    mov r14, [rax+112]
    mov r15, [rax+120]
    push [rax+128]
    mov rax, [rax]
    popfq
    jmp [rip+ziel]
.globl vm_ende
vm_ende:
    mov [rip+alt_rax], rax
    pushfq
    pop [rip+alt_f]
    mov rax, [rip+zust]
    mov [rax+8], rcx
    mov [rax+16], rdx
    mov [rax+24], rbx
    mov [rax+32], rsp
    mov [rax+40], rbp
    mov [rax+48], rsi
    mov [rax+56], rdi
    mov [rax+64], r8
    mov [rax+72], r9
    mov [rax+80], r10
    mov [rax+88], r11
    mov [rax+96], r12
    mov [rax+104], r13
    mov [rax+112], r14
    mov [rax+120], r15
    mov rsp, [rip+alt_rsp]
    mov rcx, [rip+alt_rax]
    mov [rax], rcx
    mov rcx, [rip+alt_f]
    mov [rax+128], rcx
    .irp n,0,1,2,3,4,5,6,7,8,9,10,11,12,13,14,15
    movups [rax+144+16*\n], xmm\n
    .endr
    .irp n,0,1,2,3,4,5,6,7
    movq [rax+400+8*\n], mm\n
    .endr
    emms
    movups xmm6, [rsp]
    movups xmm7, [rsp+16]
    movups xmm8, [rsp+32]
    movups xmm9, [rsp+48]
    movups xmm10, [rsp+64]
    movups xmm11, [rsp+80]
    movups xmm12, [rsp+96]
    movups xmm13, [rsp+112]
    movups xmm14, [rsp+128]
    movups xmm15, [rsp+144]
    add rsp, 168
    pop r15
    pop r14
    pop r13
    pop r12
    pop rdi
    pop rsi
    pop rbp
    pop rbx
    cld
    ret
# So groß wie der geschützte Teil eines Spiels, beschreibbar und ausführbar
.section .vm,"bwx"
.balign 4096
.globl vm
vm: .space 0x15000000
