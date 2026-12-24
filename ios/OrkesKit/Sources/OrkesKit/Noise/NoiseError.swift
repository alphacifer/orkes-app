public enum NoiseError: Error, Equatable {
  case rejected
  case truncated
  case tooLarge
  case invalidKey
}
