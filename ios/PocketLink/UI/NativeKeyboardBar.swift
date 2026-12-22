import SwiftUI
import UIKit

/// Native iPhone keyboard bridge for remote Android typing.
/// In live direct mode (default), committed Chinese Pinyin candidates, English characters,
/// Emoji, voice dictation, Backspace, and Return flow directly to Android without tapping Send.
struct NativeKeyboardBar: View {
    @Binding var isPresented: Bool
    @Binding var liveMode: Bool
    @Binding var draftText: String
    let onCommitText: (String) -> Void
    let onBackspace: () -> Void
    let onEnter: () -> Void
    let onPasteClipboard: () -> Void
    let onDismiss: () -> Void
    @Environment(\.appEnglish) private var isEn

    var body: some View {
        HStack(spacing: 8) {
            Button {
                liveMode.toggle()
                if liveMode && !draftText.isEmpty {
                    let pending = draftText
                    draftText = ""
                    onCommitText(pending)
                }
            } label: {
                HStack(spacing: 4) {
                    Circle()
                        .fill(liveMode ? Color.green : Color.orange)
                        .frame(width: 6, height: 6)
                    Text(liveMode ? L("直输", "Live", en: isEn) : L("草稿", "Draft", en: isEn))
                        .font(.caption.weight(.semibold))
                }
                .foregroundStyle(.white)
                .padding(.horizontal, 9)
                .padding(.vertical, 6)
                .background(.white.opacity(0.14), in: Capsule())
            }
            .buttonStyle(.plain)
            .accessibilityLabel(liveMode
                                ? L("切换为草稿发送模式", "Switch to draft mode", en: isEn)
                                : L("切换为实时直输模式", "Switch to live typing mode", en: isEn))

            RemoteLiveTextField(
                isFocused: isPresented,
                liveMode: liveMode,
                draftText: $draftText,
                placeholder: liveMode
                    ? L("原机键盘直输（选词/退格/回车同步）", "Live keyboard (words, backspace & Enter)", en: isEn)
                    : L("输入整段文字后点发送", "Type message then tap Send", en: isEn),
                onCommitText: onCommitText,
                onBackspace: onBackspace,
                onEnter: onEnter
            )
            .frame(height: 32)
            .padding(.horizontal, 10)
            .background(.white.opacity(0.10), in: RoundedRectangle(cornerRadius: 10, style: .continuous))

            if !liveMode {
                Button(L("发送", "Send", en: isEn)) {
                    let value = draftText
                    guard !value.isEmpty else { return }
                    draftText = ""
                    onCommitText(value)
                }
                .font(.caption.weight(.semibold))
                .foregroundStyle(.white)
                .padding(.horizontal, 11)
                .padding(.vertical, 7)
                .background(draftText.isEmpty ? Color.white.opacity(0.12) : Color.accentColor, in: Capsule())
                .disabled(draftText.isEmpty)
            }

            Button(action: onPasteClipboard) {
                Image(systemName: "doc.on.clipboard")
                    .font(.system(size: 15, weight: .medium))
                    .foregroundStyle(.white)
                    .frame(width: 32, height: 32)
                    .background(.white.opacity(0.12), in: Circle())
            }
            .buttonStyle(.plain)
            .accessibilityLabel("粘贴 iPhone 剪贴板到手机")

            Button(action: onDismiss) {
                Image(systemName: "keyboard.chevron.compact.down")
                    .font(.system(size: 16, weight: .medium))
                    .foregroundStyle(.white)
                    .frame(width: 32, height: 32)
                    .background(.white.opacity(0.12), in: Circle())
            }
            .buttonStyle(.plain)
            .accessibilityLabel("收起原机键盘")
        }
        .padding(.horizontal, 10)
        .padding(.vertical, 8)
        .background {
            let shape = RoundedRectangle(cornerRadius: 24, style: .continuous)
            ZStack {
                shape.fill(.ultraThinMaterial)
                shape.fill(
                    LinearGradient(
                        colors: [Color.white.opacity(0.14), Color.black.opacity(0.28)],
                        startPoint: .top,
                        endPoint: .bottom
                    )
                )
                shape.strokeBorder(
                    LinearGradient(
                        colors: [.white.opacity(0.46), .white.opacity(0.10), .white.opacity(0.26)],
                        startPoint: .topLeading,
                        endPoint: .bottomTrailing
                    ),
                    lineWidth: 1
                )
            }
            .shadow(color: .black.opacity(0.42), radius: 18, y: 8)
        }
    }
}

private final class LiveKeyUITextField: UITextField {
    var liveDirectMode = true
    var onRemoteBackspace: (() -> Void)?

    override func deleteBackward() {
        let hasLocalInput = !(text ?? "").isEmpty || markedTextRange != nil
        if hasLocalInput {
            super.deleteBackward()
        } else if liveDirectMode {
            onRemoteBackspace?()
        }
    }
}

private struct RemoteLiveTextField: UIViewRepresentable {
    let isFocused: Bool
    let liveMode: Bool
    @Binding var draftText: String
    let placeholder: String
    let onCommitText: (String) -> Void
    let onBackspace: () -> Void
    let onEnter: () -> Void

    func makeCoordinator() -> Coordinator {
        Coordinator(parent: self)
    }

    func makeUIView(context: Context) -> LiveKeyUITextField {
        let field = LiveKeyUITextField(frame: .zero)
        field.delegate = context.coordinator
        field.liveDirectMode = liveMode
        field.onRemoteBackspace = { [weak coordinator = context.coordinator] in
            coordinator?.parent.onBackspace()
        }
        field.textColor = .white
        field.tintColor = .systemGreen
        field.font = .systemFont(ofSize: 15)
        field.borderStyle = .none
        field.backgroundColor = .clear
        field.returnKeyType = .send
        field.autocorrectionType = .default
        field.autocapitalizationType = .none
        field.spellCheckingType = .no
        field.smartQuotesType = .no
        field.smartDashesType = .no
        field.smartInsertDeleteType = .no
        field.attributedPlaceholder = NSAttributedString(
            string: placeholder,
            attributes: [.foregroundColor: UIColor.white.withAlphaComponent(0.48)]
        )
        field.addTarget(context.coordinator, action: #selector(Coordinator.editingChanged(_:)), for: .editingChanged)
        if isFocused {
            DispatchQueue.main.async {
                field.becomeFirstResponder()
            }
        }
        return field
    }

    func updateUIView(_ field: LiveKeyUITextField, context: Context) {
        context.coordinator.parent = self
        field.liveDirectMode = liveMode
        field.attributedPlaceholder = NSAttributedString(
            string: placeholder,
            attributes: [.foregroundColor: UIColor.white.withAlphaComponent(0.48)]
        )
        if !liveMode && field.markedTextRange == nil && field.text != draftText {
            field.text = draftText
        }
        if isFocused && !field.isFirstResponder {
            DispatchQueue.main.async {
                field.becomeFirstResponder()
            }
        } else if !isFocused && field.isFirstResponder {
            field.resignFirstResponder()
        }
    }

    final class Coordinator: NSObject, UITextFieldDelegate {
        var parent: RemoteLiveTextField
        private var clearing = false

        init(parent: RemoteLiveTextField) {
            self.parent = parent
        }

        @objc func editingChanged(_ textField: UITextField) {
            guard !clearing else { return }
            if parent.liveMode {
                // Keep Pinyin / IME composition undisturbed while markedTextRange is active.
                guard textField.markedTextRange == nil else { return }
                let committed = textField.text ?? ""
                guard !committed.isEmpty else { return }
                clearing = true
                textField.text = ""
                clearing = false
                parent.onCommitText(committed)
            } else if textField.markedTextRange == nil {
                let current = textField.text ?? ""
                if parent.draftText != current {
                    parent.draftText = current
                }
            }
        }

        func textFieldShouldReturn(_ textField: UITextField) -> Bool {
            // If user is mid-Pinyin composition, allow iOS to confirm the composing text first.
            if textField.markedTextRange != nil {
                return true
            }
            if parent.liveMode {
                let remaining = textField.text ?? ""
                if !remaining.isEmpty {
                    clearing = true
                    textField.text = ""
                    clearing = false
                    parent.onCommitText(remaining)
                }
                parent.onEnter()
                return false
            } else {
                let draft = textField.text ?? parent.draftText
                if !draft.isEmpty {
                    clearing = true
                    textField.text = ""
                    clearing = false
                    parent.draftText = ""
                    parent.onCommitText(draft)
                } else {
                    parent.onEnter()
                }
                return false
            }
        }
    }
}
