import Foundation
// Private stdin/stdout harness for synthetic test data only.
while let line = readLine() {
  guard let result = Engine.transition(line) else { exit(1) }
  print(result)
  fflush(stdout)
}
