import Foundation
import Vision
let input = URL(fileURLWithPath: CommandLine.arguments[1])
let recognize = VNRecognizeTextRequest()
recognize.recognitionLevel = .accurate
recognize.recognitionLanguages = ["zh-Hans", "en-US"]
try VNImageRequestHandler(url: input).perform([recognize])
for observation in recognize.results ?? [] {
    guard let text = observation.topCandidates(1).first?.string else { continue }
    let bounds = observation.boundingBox
    print(String(format: "%.1f %.1f", bounds.midX * 402, (1 - bounds.midY) * 874), text)
}
