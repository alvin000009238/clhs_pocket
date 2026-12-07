import Foundation

enum RecordDateOrder {
    static func newestFirst<Element>(_ rows: [Element], date: (Element) -> String) -> [Element] {
        rows.map { ($0, key(for: date($0))) }
            .sorted { ($0.1 ?? 0) > ($1.1 ?? 0) }
            .map(\.0)
    }

    private static func key(for source: String) -> Int? {
        let pattern = /^(?:民國)?([0-9]{2,4})[年\/.\-]([0-9]{1,2})[月\/.\-]([0-9]{1,2})(?:日)?(?:\s*[（(].*[）)])?$/
        guard let match = source.trimmingCharacters(in: .whitespacesAndNewlines).wholeMatch(of: pattern),
              let year = Int(match.1), let month = Int(match.2), let day = Int(match.3) else { return nil }
        let fullYear = year < 1000 ? year + 1911 : year
        let components = DateComponents(year: fullYear, month: month, day: day)
        guard components.isValidDate(in: Calendar(identifier: .gregorian)) else { return nil }
        return fullYear * 10_000 + month * 100 + day
    }
}
