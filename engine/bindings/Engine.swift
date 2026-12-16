import SprigsEngine

enum Engine {
  static func transition(_ input: String) -> String? {
    guard !input.utf8.contains(0), let result = input.withCString({ sprigs_transition($0) })
    else { return nil }
    defer { sprigs_free(result) }
    return String(validatingUTF8: result)
  }
}
