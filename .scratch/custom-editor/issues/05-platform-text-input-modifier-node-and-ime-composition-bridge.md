# 05: Multiplatform PlatformTextInputModifierNode and Local IME Composition Bridge

Type: grilling
Status: open
Blocked by: 03, 04

## Question

How should the custom `PlatformTextInputModifierNode` and `TextInputSession` implementation manage keyboard and IME input across Desktop (JVM), Android, iOS, and Web (`wasmJs`)?

Specifically:
1. Which Compose Multiplatform `PlatformTextInputModifierNode` / platform input session APIs are used across `jvm`, `android`, `iosArm64`/`iosSimulatorArm64`, and `wasmJs` to establish text input sessions, report cursor/anchor rectangles to the OS IME window, and receive `EditCommand` / key events?
2. How does the local `IME Composition Buffer` overlay uncommitted composition text (`SetComposingText`, dead keys, CJK phonetic candidates) onto the active block's visual `TextMeasurer` input and adjust visual span/inlay offsets without mutating `RichTextCrdt` or broadcasting network traffic until `CommitText` / `FinishComposingText`?
3. How are concurrent remote CRDT patches reconciled when they land before, inside, or after a block with an active local IME composition session, and how does focus transfer smoothly between blocks (or table cells) on block split/merge without dropping the platform software keyboard or IME session?
