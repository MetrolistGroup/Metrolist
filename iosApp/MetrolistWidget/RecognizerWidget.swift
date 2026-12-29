import SwiftUI
import WidgetKit

// Written by IosRecognitionWidget in shared/src/iosMain.
struct RecognitionSnapshot: Decodable {
    let state: String
    let title: String?
    let artist: String?
    let message: String?
    let artwork: String?
    let openUrl: String?
    let palette: WidgetPalette?
    let updatedAtMs: Double
    let squigglyShapes: Bool?

    var useSquigglyShapes: Bool { squigglyShapes ?? true }

    static func load() -> RecognitionSnapshot? {
        WidgetStore.decode(RecognitionSnapshot.self, forKey: "MetrolistWidgetRecognition")
    }

    // A recording takes seconds; one still listening after this was cut short by the app closing.
    static let listeningTimeout: TimeInterval = 60

    var listeningUntil: Date? {
        guard state == "listening" else { return nil }
        let until = Date(timeIntervalSince1970: updatedAtMs / 1_000).addingTimeInterval(Self.listeningTimeout)
        return until > Date() ? until : nil
    }
}

struct RecognitionEntry: TimelineEntry {
    let date: Date
    let snapshot: RecognitionSnapshot?
    let labels: WidgetLabels?
}

struct RecognitionProvider: TimelineProvider {
    func placeholder(in context: Context) -> RecognitionEntry {
        RecognitionEntry(date: Date(), snapshot: nil, labels: nil)
    }

    func getSnapshot(in context: Context, completion: @escaping (RecognitionEntry) -> Void) {
        completion(RecognitionEntry(date: Date(), snapshot: .load(), labels: .load()))
    }

    func getTimeline(in context: Context, completion: @escaping (Timeline<RecognitionEntry>) -> Void) {
        let snapshot = RecognitionSnapshot.load()
        let labels = WidgetLabels.load()
        var entries = [RecognitionEntry(date: Date(), snapshot: snapshot, labels: labels)]
        if let until = snapshot?.listeningUntil {
            entries.append(RecognitionEntry(date: until, snapshot: snapshot, labels: labels))
        }
        completion(Timeline(entries: entries, policy: .never))
    }
}

struct RecognizerWidget: Widget {
    var body: some WidgetConfiguration {
        let labels = WidgetLabels.load()
        return StaticConfiguration(kind: "MetrolistRecognizerWidget", provider: RecognitionProvider()) { entry in
            RecognizerWidgetView(entry: entry)
        }
        .configurationDisplayName(labels?.recognizer ?? WidgetStore.appName)
        .description(labels?.recognizerDescription ?? "")
        .supportedFamilies([.systemSmall, .systemMedium, .accessoryCircular])
    }
}

/// Opens Metrolist to identify the song playing nearby, then shows the latest result.
private struct RecognizerWidgetView: View {
    let entry: RecognitionEntry
    @Environment(\.widgetFamily) private var family
    @Environment(\.colorScheme) private var colorScheme

    private var labels: WidgetLabels? { entry.labels }
    private var theme: WidgetTheme { entry.snapshot?.palette?.theme(colorScheme) ?? .system }

    private var isListening: Bool {
        guard let snapshot = entry.snapshot, snapshot.state == "listening" else { return false }
        return Date(timeIntervalSince1970: snapshot.updatedAtMs / 1_000).addingTimeInterval(RecognitionSnapshot.listeningTimeout) > entry.date
    }

    private var match: RecognitionSnapshot? {
        entry.snapshot.flatMap { $0.state == "match" ? $0 : nil }
    }

    private var resultUrl: URL? {
        match?.openUrl.flatMap { URL(string: $0) }
    }

    private var title: String {
        if isListening { return labels?.listening ?? "" }
        if let match { return match.title ?? "" }
        switch entry.snapshot?.state {
        case "noMatch": return labels?.noMatch ?? ""
        case "error": return labels?.recognitionFailed ?? ""
        default: return labels?.tapToIdentify ?? ""
        }
    }

    private var subtitle: String? {
        if isListening { return nil }
        if let match { return match.artist }
        return entry.snapshot?.state == "error" ? entry.snapshot?.message : nil
    }

    var body: some View {
        content
            .widgetURL(WidgetLinks.recognize)
            .containerBackground(for: .widget) {
                if family == .accessoryCircular {
                    Color.clear
                } else {
                    theme.surface
                }
            }
    }

    @ViewBuilder private var content: some View {
        switch family {
        case .accessoryCircular:
            ZStack {
                AccessoryWidgetBackground()
                Image(systemName: isListening ? "waveform" : "mic.fill")
                    .font(.system(size: 22, weight: .semibold))
                    .widgetAccentable()
            }
            .accessibilityLabel(labels?.identifySong ?? "")
        case .systemMedium:
            HStack(spacing: 14) {
                mic
                    .frame(width: 84, height: 84)
                    .accessibilityLabel(labels?.identifySong ?? "")
                if let url = resultUrl {
                    Link(destination: url) {
                        details
                            .frame(maxWidth: .infinity, alignment: .leading)
                    }
                } else {
                    details
                        .frame(maxWidth: .infinity, alignment: .leading)
                }
                if let match, let url = resultUrl {
                    Link(destination: url) {
                        ArtworkView(name: match.artwork, theme: theme)
                            .aspectRatio(1, contentMode: .fit)
                            .clipShape(CookieShape(lobes: 9, depth: 0.14, squiggly: match.useSquigglyShapes))
                            .frame(width: 84, height: 84)
                    }
                    .accessibilityLabel(labels?.openResult ?? "")
                }
            }
        default:
            VStack(alignment: .leading, spacing: 8) {
                mic
                    .frame(width: 48, height: 48)
                    .accessibilityLabel(labels?.identifySong ?? "")
                Spacer(minLength: 0)
                details
            }
            .frame(maxWidth: .infinity, alignment: .leading)
        }
    }

    private var mic: some View {
        GeometryReader { proxy in
            ZStack {
                CookieShape(lobes: 12, squiggly: entry.snapshot?.useSquigglyShapes ?? true).fill(isListening ? theme.primary : theme.primaryContainer)
                Image(systemName: isListening ? "waveform" : "mic.fill")
                    .font(.system(size: min(proxy.size.width, proxy.size.height) * 0.38, weight: .semibold))
                    .foregroundStyle(isListening ? theme.onPrimary : theme.onPrimaryContainer)
            }
        }
    }

    private var details: some View {
        VStack(alignment: .leading, spacing: 2) {
            Text(title)
                .font(.subheadline.weight(.semibold))
                .foregroundStyle(theme.onSurface)
                .lineLimit(2)
            if let subtitle {
                Text(subtitle)
                    .font(.caption)
                    .foregroundStyle(theme.onSurfaceVariant)
                    .lineLimit(1)
            }
        }
    }
}
