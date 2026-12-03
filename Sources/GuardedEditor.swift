import SwiftUI
import UIKit

/// Hosts one sheet's draft. Both the close button and a pull-down go through requestClose.
struct GuardedEditor<Content: View>: View {
    let isDirty: Bool
    let canSave: Bool
    let message: String
    let onSave: () -> Void
    @ViewBuilder let content: (@escaping () -> Void) -> Content

    @Environment(\.dismiss) private var dismiss
    @State private var asking = false

    init(isDirty: Bool, canSave: Bool = true, message: String = "변경한 내용이 있어요.",
         onSave: @escaping () -> Void, @ViewBuilder content: @escaping (@escaping () -> Void) -> Content) {
        self.isDirty = isDirty
        self.canSave = canSave
        self.message = message
        self.onSave = onSave
        self.content = content
    }

    var body: some View {
        content {
            if isDirty { asking = true } else { dismiss() }
        }
        .interactiveDismissDisabled(isDirty)
        .background(SheetDismissAttempt(isDirty: isDirty) { asking = true }.frame(width: 0, height: 0))
        .alert("저장할까요?", isPresented: $asking) {
            Button("저장", action: onSave).disabled(!canSave)
            Button("저장하지 않고 닫기", role: .destructive) { dismiss() }
            Button("계속 편집", role: .cancel) {}
        } message: { Text(message) }
    }
}

/// SwiftUI can prevent an interactive dismissal on iOS 17. UIKit supplies the attempted-dismiss callback.
private struct SheetDismissAttempt: UIViewControllerRepresentable {
    let isDirty: Bool
    let onAttempt: () -> Void

    func makeUIViewController(context: Context) -> Observer { Observer() }

    func updateUIViewController(_ observer: Observer, context: Context) {
        observer.didAttempt = isDirty ? onAttempt : nil
        observer.updateDelegate()
    }

    static func dismantleUIViewController(_ observer: Observer, coordinator: ()) { observer.restoreDelegate() }

    final class Observer: UIViewController {
        var didAttempt: (() -> Void)?
        private weak var presentation: UIPresentationController?
        private let proxy = Delegate()

        override func viewDidAppear(_ animated: Bool) {
            super.viewDidAppear(animated)
            updateDelegate()
        }

        override func didMove(toParent parent: UIViewController?) {
            super.didMove(toParent: parent)
            if parent == nil { restoreDelegate() } else { updateDelegate() }
        }

        func updateDelegate() {
            guard let didAttempt else { restoreDelegate(); return }
            var owner = parent
            while let controller = owner {
                if let pc = controller.presentationController, pc.presentedViewController === controller,
                   controller.presentingViewController != nil {
                    if presentation !== pc { restoreDelegate() }
                    presentation = pc
                    if pc.delegate !== proxy {
                        proxy.previous = pc.delegate
                        pc.delegate = proxy
                    }
                    proxy.didAttempt = didAttempt
                    return
                }
                owner = controller.parent
            }
        }

        func restoreDelegate() {
            if let presentation, presentation.delegate === proxy { presentation.delegate = proxy.previous }
            proxy.previous = nil
            proxy.didAttempt = nil
            presentation = nil
        }
    }

    // Preserve the presentation owner's adaptive behavior and dismissal bookkeeping.
    private final class Delegate: NSObject, UIAdaptivePresentationControllerDelegate {
        weak var previous: UIAdaptivePresentationControllerDelegate?
        var didAttempt: (() -> Void)?

        func presentationControllerShouldDismiss(_ presentationController: UIPresentationController) -> Bool { false }
        func presentationControllerDidAttemptToDismiss(_ presentationController: UIPresentationController) { didAttempt?() }

        override func responds(to selector: Selector!) -> Bool {
            super.responds(to: selector) || previous?.responds(to: selector) == true
        }

        override func forwardingTarget(for selector: Selector!) -> Any? {
            if previous?.responds(to: selector) == true { return previous }
            return super.forwardingTarget(for: selector)
        }
    }
}
