import Foundation
final class RadioFixtures: URLProtocol {
  override class func canInit(with request: URLRequest) -> Bool { request.url?.scheme == "https" }
  override class func canonicalRequest(for request: URLRequest) -> URLRequest { request }
  override func stopLoading() {}
  override func startLoading() {
    let url = request.url!
    var data = request.httpBody ?? Data()
    if data.isEmpty, let input = request.httpBodyStream {
      input.open()
      defer { input.close() }
      var buffer = [UInt8](repeating:0, count:4096)
      while true {
        let size = input.read(&buffer, maxLength:buffer.count)
        if size <= 0 { break }
        data.append(buffer, count:size)
      }
    }
    let json = (try? JSONSerialization.jsonObject(with:data)) as? [String:Any]
    let id = json?["videoId"] as? String ?? ""
    let artist = "DG e Batidão Stronda"
    var payload: [String:Any] = ["data":[]]
    if url.path.hasSuffix("/search"),url.host == "music.youtube.com" {
      func column(_ value:String) -> [String:Any] {
        ["musicResponsiveListItemFlexColumnRenderer":["text":["runs":[["text":value]]]]]
      }
      func hit(_ vid:String,_ name:String) -> [String:Any] {
        ["musicResponsiveListItemRenderer":["playlistItemData":["videoId":vid],"flexColumns":[column(name),column(artist)]] as [String:Any]]
      }
      payload = ["contents":[hit("fixture0003","Resenha 062"),hit("fixture0001","Resenha 011")]]
    } else if url.path.hasSuffix("/next") {
      if id == "fixture0003" { Thread.sleep(forTimeInterval:1) }
      if id == "fixture0001" {
        payload = ["playlistPanelVideoRenderer":["videoId":"fixture0002","title":["simpleText":"Patricinha"],"longBylineText":["simpleText":artist]] as [String:Any]]
      }
    } else if url.path.hasSuffix("/player"), let wav = Bundle.main.url(forResource:"radio"+String(id.suffix(1)), withExtension:"wav") {
      let fmt: [String:Any] = ["itag":18,"url":wav.absoluteString]
      payload = ["videoDetails":["videoId":id], "streamingData":["formats":[fmt]]]
    }
    client?.urlProtocol(self,didReceive:HTTPURLResponse(url:url,statusCode:200,httpVersion:nil,headerFields:nil)!,cacheStoragePolicy:.notAllowed)
    client?.urlProtocol(self,didLoad:try! JSONSerialization.data(withJSONObject:payload))
    client?.urlProtocolDidFinishLoading(self)
  }
}
