import OrkesKit
import SwiftUI

struct PairingView: View {
  let model: PairingViewModel
  @Environment(\.dismiss) private var dismiss

  var body: some View {
    NavigationStack {
      Group {
        switch model.state {
        case .scanning:
          ScannerView { text in Task { await model.scanned(text) } }
            .ignoresSafeArea()
            .overlay(alignment: .bottom) {
              Text("Scan the QR code Orkes shows in Orchestrator Settings.")
                .padding()
                .background(.regularMaterial, in: .rect(cornerRadius: 12))
                .padding()
            }
        case .connecting:
          ProgressView("Connecting…")
        case .awaitingApproval(let desktop):
          ContentUnavailableView {
            Label("Allow This Phone", systemImage: "hand.raised")
          } description: {
            Text("Choose Allow in Orkes on \(desktop).")
          } actions: {
            ProgressView()
          }
        case .paired(let desktop):
          ContentUnavailableView {
            Label("Paired", systemImage: "checkmark.circle")
          } description: {
            Text("\(desktop) is paired with this phone.")
          } actions: {
            Button("Done") { dismiss() }.buttonStyle(.borderedProminent)
          }
        case .failed(let reason):
          ContentUnavailableView {
            Label("Not Paired", systemImage: "xmark.circle")
          } description: {
            Text(reason)
          } actions: {
            Button("Scan Again") { model.scanAgain() }
          }
        }
      }
      .navigationTitle("Pair a Desktop")
      .navigationBarTitleDisplayMode(.inline)
      .toolbar {
        Button("Cancel") { dismiss() }
      }
    }
  }
}
