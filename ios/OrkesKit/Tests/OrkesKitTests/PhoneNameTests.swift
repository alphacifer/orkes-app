import Testing

@testable import OrkesKit

struct PhoneNameTests {
  @Test func aGenericNameBecomesTheModel() {
    #expect(phoneName(given: "iPhone", model: "iPhone18,1") == "iPhone 17 Pro")
  }

  @Test func aNameOfItsOwnStays() {
    #expect(phoneName(given: "Lily's iPhone", model: "iPhone18,1") == "Lily's iPhone")
  }

  @Test func anUnknownModelKeepsTheGenericName() {
    #expect(phoneName(given: "iPhone", model: "iPhone99,1") == "iPhone")
    #expect(phoneName(given: "iPad", model: "iPad16,1") == "iPad")
  }
}
