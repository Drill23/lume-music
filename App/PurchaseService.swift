import SwiftUI
import CoreImage
import CoreImage.CIFilterBuiltins
import CryptoKit

// MARK: - Modelos (contrato v2 / v2.1 / v2.2)

struct PurchaseOrder: Codable, Equatable {
  var orderId: String
  var amountText: String
  var plan: String
  /// URL do checkout externo (ex.: Stripe Checkout para cartão/Apple Pay/Google Pay).
  var checkoutUrl: String?
  var pixKey: String?
  var pixName: String?
  var copiaECola: String
  /// true = Pix dinâmico confirmado sozinho pelo painel (sem "Já paguei").
  var automatic: Bool
  var pollSeconds: Int
  var expiresAt: Double?
  /// "pix" ou "stripe" (opcional para compatibilidade com pedidos salvos antes da 6.3).
  var method: String?

  var isStripe: Bool { method == "stripe" || (copiaECola.isEmpty && checkoutUrl != nil) }
  /// "R$ 5,00" → "R$ 5" · "US$ 5.00" → "US$ 5"
  var shortPrice: String { PurchaseService.shortPrice(amountText) }
}

struct PaymentMethodOption: Equatable {
  var available: Bool
  var amount: Int
  var amountText: String
  var currency: String
}

enum PurchaseStatus: String { case pending, review, paid, canceled }

// BEGIN CheckoutReturn
struct CheckoutReturn {
  private let tag: String
  private var departed = false
  private var callback = false
  init(_ tag: String) { self.tag = tag }
  mutating func background() { departed = true }
  mutating func received(_ fragment: String?) { if fragment == tag { callback = true } }
  func eligible(active: Bool, elapsed: Duration) throws -> Bool {
    guard elapsed >= .zero, elapsed < .seconds(120) else { throw URLError(.timedOut) }
    return active && (departed || callback)
  }
}
// END CheckoutReturn

// MARK: - Serviço de compra

@MainActor
final class PurchaseService: ObservableObject {
  static let shared = PurchaseService(access: AccessService.shared)

  @Published private(set) var order: PurchaseOrder?
  @Published private(set) var status: PurchaseStatus = .pending
  @Published private(set) var message: String?
  @Published private(set) var loading = false
  @Published private(set) var claiming = false
  @Published var errorText: String?
  /// Último preço conhecido do painel ("R$ 10" ou "US$ 5"). Antes de saber, os botões ficam sem preço.
  @Published private(set) var priceText: String?
  @Published private(set) var betaOffer: BetaOfferInfo?
  @Published private(set) var decliningBetaOffer = false
  @Published var buyerEmail: String = "" {
    didSet {
      let clean = buyerEmail.trimmingCharacters(in: .whitespacesAndNewlines).lowercased()
      if Self.isValidEmail(clean) {
        defaults.set(clean, forKey: "lume.purchase.buyerEmail")
      }
    }
  }
  @Published private(set) var pixMethod: PaymentMethodOption?
  @Published private(set) var stripeMethod: PaymentMethodOption?
  @Published private(set) var selectedMethod: String = "pix"
  private var userPickedMethod = false

  var stripeAvailable: Bool { stripeMethod?.available == true }
  var pixAvailable: Bool { pixMethod?.available ?? true }
  var hasBothMethods: Bool { pixAvailable && stripeAvailable }
  var activePriceText: String? {
    if selectedMethod == "stripe" {
      if let s = stripeMethod?.amountText, !s.isEmpty { return s }
      return "US$ 5.00"
    }
    if let p = pixMethod?.amountText, !p.isEmpty { return p }
    if let p = priceText, !p.isEmpty, !Self.isUSDPrice(p) { return p }
    return nil
  }

  func selectMethod(_ method: String) {
    let target = (method == "stripe" && stripeAvailable) ? "stripe" : "pix"
    userPickedMethod = true
    selectedMethod = target
    errorText = nil
    if let o = order, o.isStripe != (target == "stripe") {
      order = nil
      savePending(nil)
    }
    if let p = activePriceText {
      priceText = Self.shortPrice(p)
    }
  }

  private let access: AccessService
  private let defaults: UserDefaults
  private var pollTask: Task<Void, Never>?

  /// `-LMDebugUpgrade`: dados falsos locais (sem rede). `-LMDebugManual` simula o modo Pix manual.
  let debugUpgrade: Bool
  let debugManual: Bool

  init(access: AccessService, defaults: UserDefaults = .standard, debug: Bool? = nil) {
    self.access = access
    self.defaults = defaults
    let args = ProcessInfo.processInfo.arguments
    let onDevice = debug ?? true
    debugUpgrade = onDevice && args.contains("-LMDebugUpgrade")
    debugManual = onDevice && args.contains("-LMDebugManual")
    if let data = defaults.data(forKey: "lume.purchase.pending"), let o = try? JSONDecoder().decode(PurchaseOrder.self, from: data) {
      order = o
      selectedMethod = o.isStripe ? "stripe" : "pix"
    }
    if let cached = defaults.string(forKey: "lume.purchase.priceText"), !cached.isEmpty,
       selectedMethod == "stripe" || !Self.isUSDPrice(cached) {
      priceText = cached
    }
    if let savedEmail = defaults.string(forKey: "lume.purchase.buyerEmail"), !savedEmail.isEmpty {
      buyerEmail = savedEmail
    }
  }

  nonisolated static func isValidEmail(_ raw: String) -> Bool {
    let s = raw.trimmingCharacters(in: .whitespacesAndNewlines).lowercased()
    guard s.count >= 5 && s.count <= 120 && !s.contains(" ") else { return false }
    let parts = s.split(separator: "@", omittingEmptySubsequences: false)
    guard parts.count == 2, !parts[0].isEmpty, parts[1].contains(".") else { return false }
    let dom = parts[1].split(separator: ".", omittingEmptySubsequences: false)
    return dom.count >= 2 && dom.allSatisfy { !$0.isEmpty } && (dom.last?.count ?? 0) >= 2
  }

  nonisolated static func shortPrice(_ text: String) -> String {
    text.replacingOccurrences(of: ",00", with: "").replacingOccurrences(of: ".00", with: "")
  }

  nonisolated static func isUSDPrice(_ text: String) -> Bool {
    let upper = text.uppercased()
    return upper.contains("US$") || upper.contains("USD") || (upper.contains("$") && !upper.contains("R$"))
  }

  nonisolated static let brazilTimeZones: Set<String> = [
    "America/Sao_Paulo", "America/Fortaleza", "America/Recife", "America/Bahia",
    "America/Belem", "America/Manaus", "America/Cuiaba", "America/Campo_Grande",
    "America/Porto_Velho", "America/Rio_Branco", "America/Boa_Vista", "America/Maceio",
    "America/Araguaina", "America/Santarem", "America/Noronha", "America/Eirunepe",
    "Brazil/East", "Brazil/West", "Brazil/Acre", "Brazil/DeNoronha",
  ]

  nonisolated static func isBrazilTimeZone(_ timeZone: TimeZone = .current) -> Bool {
    brazilTimeZones.contains(timeZone.identifier)
  }

  /// No Brasil (IP BR ou fuso horário brasileiro, mesmo sob VPN/Private Relay/Starlink), o padrão é sempre Pix em Real.
  nonisolated static func resolveDefaultMethod(serverDefault: String?, stripeAvailable: Bool, timeZone: TimeZone = .current) -> String {
    guard stripeAvailable else { return "pix" }
    if isBrazilTimeZone(timeZone) { return "pix" }
    return serverDefault?.lowercased() == "stripe" ? "stripe" : "pix"
  }

  /// Formata preços em BRL ("R$ 10,00") ou USD ("US$ 5.00") seguindo o idioma do app. Sem número no texto, devolve como veio.
  nonisolated static func localizedPrice(_ text: String) -> String {
    guard let r = text.range(of: #"[0-9]+(?:[.,][0-9]{1,2})?"#, options: .regularExpression) else { return text }
    let num = text[r].replacingOccurrences(of: ",", with: ".")
    guard let value = Double(num) else { return text }
    let isUSD = isUSDPrice(text)
    let f = NumberFormatter()
    f.numberStyle = .currency
    f.currencyCode = isUSD ? "USD" : "BRL"
    f.locale = LumeI18n.locale
    let whole = value.rounded() == value
    f.minimumFractionDigits = whole ? 0 : 2
    f.maximumFractionDigits = whole ? 0 : 2
    return f.string(from: NSNumber(value: value)) ?? text
  }

  /// Compra disponível: painel configurado (ou mock/debug).
  var available: Bool { access.panelAvailable || debugUpgrade }

  // MARK: Chaves de estado local

  var pinPending: Bool {
    get { defaults.bool(forKey: "lume.purchase.pinPending") }
    set { defaults.set(newValue, forKey: "lume.purchase.pinPending") }
  }
  var pinSet: Bool {
    get { defaults.bool(forKey: "lume.purchase.pinSet") }
    set { defaults.set(newValue, forKey: "lume.purchase.pinSet") }
  }

  private func savePending(_ o: PurchaseOrder?) {
    if let o, let data = try? JSONEncoder().encode(o) { defaults.set(data, forKey: "lume.purchase.pending") }
    else { defaults.removeObject(forKey: "lume.purchase.pending") }
  }

  // MARK: Criar pedido

  /// Ao abrir a tela: primeiro verifica se já existe pedido PAGO neste aparelho (inclusive pedidos antigos/travados),
  /// depois checa pedido pendente e só então carrega o preço (nunca cria duplicado nem sobrescreve pago).
  func prepare() async {
    errorText = nil
    if debugUpgrade { loadDebugOrder(); return }
    guard available else { errorText = L("O painel ainda não está disponível. Tente de novo mais tarde."); return }
    if await checkPaidOrderForDevice() { return }
    await fetchConfig()
  }

  /// Consulta no servidor se existe QUALQUER pedido pago para este aparelho (Pix ou Stripe), mesmo sem `orderId` salvo
  /// localmente (ex.: usuário fechou o Pix, app reiniciou, pedido expirou localmente ou travou em "Pago · App não ativou").
  /// Se encontrar, ativa o Vitalício automaticamente na hora e mostra o código na tela!
  @discardableResult
  func checkPaidOrderForDevice() async -> Bool {
    guard !debugUpgrade else { return false }
    if access.isLifetime { return false }
    await access.ensureConfig()
    guard available else { return false }

    // 1) Se havia pedido pendente salvo, consulta o status dele primeiro (mesmo que expiresAt tenha acabado de passar!)
    if order != nil {
      await refreshStatus()
      if access.isLifetime || access.vault.get(AccessKeys.paidCode) != nil { return true }
    }

    // 2) Consulta direta por deviceId no servidor (POST /api/purchase/restore { device }): recupera pedidos pagos travados!
    do {
      let info = try await access.restoreLifetime(code: nil, order: nil, deviceOnly: true)
      if info.lifetime {
        stopPolling()
        order = nil
        savePending(nil)
        access.vault.remove(AccessKeys.paidCode)
        if let oid = info.purchase, !oid.isEmpty { access.noteLifetimeOrder(oid) }
        if !pinSet { pinPending = true }
        Popups.shared.showUpgrade = false
        Popups.shared.present(.paid(code: info.code, order: info.purchase, debug: false))
        return true
      }
    } catch {
      // Sem compra paga para este aparelho (ou sem rede): segue fluxo normal silenciosamente.
    }
    return false
  }

  /// GET /api/purchase/config: consulta preço e oferta beta do aparelho sem criar pedido no painel.
  func fetchConfig() async {
    guard !debugUpgrade else { return }
    await access.ensureConfig()
    guard let (status, json) = try? await access.send(
      "GET",
      "/api/purchase/config",
      query: ["device": access.deviceId, "hw": access.hardwareFingerprint],
      timeout: 8
    ), status == 200, (json["ok"] as? Bool) == true else { return }
    if let methods = json["methods"] as? [String: Any] {
      if let px = methods["pix"] as? [String: Any] {
        pixMethod = PaymentMethodOption(
          available: (px["available"] as? Bool) ?? true,
          amount: (px["amount"] as? Int) ?? (json["amount"] as? Int) ?? 1000,
          amountText: (px["amountText"] as? String) ?? (json["amountText"] as? String) ?? "R$ 10,00",
          currency: (px["currency"] as? String) ?? "BRL"
        )
      }
      if let st = methods["stripe"] as? [String: Any] {
        stripeMethod = PaymentMethodOption(
          available: (st["available"] as? Bool) ?? false,
          amount: (st["amount"] as? Int) ?? 500,
          amountText: (st["amountText"] as? String) ?? "US$ 5.00",
          currency: (st["currency"] as? String) ?? "USD"
        )
      }
    }
    let resolvedDefault = Self.resolveDefaultMethod(serverDefault: json["defaultMethod"] as? String, stripeAvailable: stripeAvailable)
    if let existing = order {
      if existing.isStripe && !stripeAvailable {
        order = nil
        savePending(nil)
        selectedMethod = "pix"
      } else {
        selectedMethod = existing.isStripe ? "stripe" : "pix"
      }
    } else if !userPickedMethod {
      selectedMethod = resolvedDefault
    } else if selectedMethod == "stripe" && !stripeAvailable {
      selectedMethod = "pix"
    }
    let effectiveText = activePriceText ?? (json["amountText"] as? String)
    if let text = effectiveText, !text.isEmpty {
      let short = Self.shortPrice(text)
      priceText = short
    }
    if let pixText = pixMethod?.amountText ?? (json["amountText"] as? String), !pixText.isEmpty, !Self.isUSDPrice(pixText) {
      defaults.set(Self.shortPrice(pixText), forKey: "lume.purchase.priceText")
    }
    if access.isLifetime {
      betaOffer = nil
      return
    }
    if let bo = json["betaOffer"] as? [String: Any], (bo["eligible"] as? Bool) == true {
      var parsed = BetaOfferInfo(
        noticeId: ((bo["noticeId"] as? String) ?? "").trimmingCharacters(in: .whitespacesAndNewlines),
        priceCents: (bo["priceCents"] as? Int) ?? 500,
        priceText: ((bo["priceText"] as? String) ?? "R$ 5,00").trimmingCharacters(in: .whitespacesAndNewlines),
        regularPriceText: ((bo["regularPriceText"] as? String) ?? "R$ 10,00").trimmingCharacters(in: .whitespacesAndNewlines),
        title: ((bo["title"] as? String) ?? L("Oferta especial para testadores beta")).trimmingCharacters(in: .whitespacesAndNewlines),
        noticeMessage: ((bo["noticeMessage"] as? String) ?? "").trimmingCharacters(in: .whitespacesAndNewlines),
        expiryMessage: ((bo["expiryMessage"] as? String) ?? "").trimmingCharacters(in: .whitespacesAndNewlines),
        trialExpired: (bo["trialExpired"] as? Bool) ?? false,
        expiresAt: (bo["expiresAt"] as? Double) ?? (bo["expiresAt"] as? Int).map(Double.init)
      )
      if LumeI18n.currentCode != "pt-BR" {
        if !parsed.title.isEmpty { parsed.title = await LyricsService.shared.translatePlainText(parsed.title) }
        if !parsed.noticeMessage.isEmpty { parsed.noticeMessage = await LyricsService.shared.translatePlainText(parsed.noticeMessage) }
        if !parsed.expiryMessage.isEmpty { parsed.expiryMessage = await LyricsService.shared.translatePlainText(parsed.expiryMessage) }
      }
      betaOffer = parsed
    } else {
      betaOffer = nil
    }
  }

  func hasSeenBetaNotice(_ noticeId: String) -> Bool {
    guard !noticeId.isEmpty else { return true }
    return defaults.string(forKey: "lume.betaNotice.seenId") == noticeId
  }

  func markBetaNoticeSeen(_ noticeId: String) {
    guard !noticeId.isEmpty else { return }
    defaults.set(noticeId, forKey: "lume.betaNotice.seenId")
  }

  /// Recusa definitivamente a oferta de R$ 5 no painel; a partir daqui o aparelho passa a pagar o valor normal (R$ 10).
  func declineBetaOffer() async -> Bool {
    guard !decliningBetaOffer else { return false }
    decliningBetaOffer = true
    errorText = nil
    defer { decliningBetaOffer = false }
    await access.ensureConfig()
    do {
      let body: [String: Any] = ["device": access.deviceId, "hw": access.hardwareFingerprint]
      let (status, json) = try await access.send("POST", "/api/purchase/beta-offer/decline", body: body, timeout: 10)
      guard status == 200, (json["ok"] as? Bool) == true else {
        errorText = (json["message"] as? String) ?? AccessService.defaultMessage(status)
        return false
      }
      if let id = betaOffer?.noticeId, !id.isEmpty { markBetaNoticeSeen(id) }
      betaOffer = nil
      order = nil
      savePending(nil)
      if let text = json["amountText"] as? String, !text.isEmpty {
        let short = Self.shortPrice(text)
        priceText = short
        defaults.set(short, forKey: "lume.purchase.priceText")
      }
      return true
    } catch {
      errorText = AccessError.display(error)
      return false
    }
  }

  func resetOrderAndCreate() async {
    errorText = nil
    // Trava anti-duplicidade: antes de gerar um novo Pix, checa se o pedido anterior (ou qualquer outro) já foi pago!
    if await checkPaidOrderForDevice() { return }
    if selectedMethod == "pix" && !Self.isValidEmail(buyerEmail) {
      errorText = L("Informe seu e-mail antes de gerar outro código Pix.")
      return
    }
    order = nil
    savePending(nil)
    await create()
  }

  private var waitingForBrowser: CheckoutReturn?
  func checkoutBackground() { waitingForBrowser?.background() }
  func checkoutReturned(_ tag: String?) { waitingForBrowser?.received(tag) }

  private func browserOrigin(device: String) async throws -> String {
    guard UIApplication.shared.applicationState == .active, waitingForBrowser == nil else { throw URLError(.cancelled) }
    let secret = SymmetricKey(size: .bits256).withUnsafeBytes { data in
      data.map { String(format: "%02x", $0) }.joined()
    }
    let tag = SHA256.hash(data: Data(("lume.music.pix.v1:" + secret + ":" + device).utf8))
      .map { String(format: "%02x", $0) }.joined()
    let started = ContinuousClock.now
    waitingForBrowser = CheckoutReturn(tag)
    defer { waitingForBrowser = nil }
    guard let url = URL(string: "https://lume-music-enq.pages.dev/continuar?ios=1#" + tag),
          await UIApplication.shared.open(url) else { throw URLError(.cannotOpenFile) }
    func canResume() throws -> Bool {
      try Task.checkCancellation()
      return try waitingForBrowser?.eligible(active: UIApplication.shared.applicationState == .active,
                                            elapsed: started.duration(to: .now)) == true
    }
    var delay = 250
    while true {
      if try canResume() {
        let (status, reply) = try await access.send("POST", "/api/purchase/origin/status",
          body: ["device":device, "originSecret":secret], timeout: 6)
        guard status == 200, let ready = reply["ready"] as? Bool else { throw URLError(.badServerResponse) }
        if ready, try canResume() { return secret }
        try await Task.sleep(for: .milliseconds(delay))
        delay = min(4000, delay * 2)
      } else { try await Task.sleep(for: .milliseconds(120)) }
    }
  }

  @discardableResult
  func create(method overrideMethod: String? = nil) async -> PurchaseOrder? {
    guard !debugUpgrade else { loadDebugOrder(); return order }
    guard !loading else { return nil }
    let useMethod = overrideMethod ?? selectedMethod
    let cleanEmail = buyerEmail.trimmingCharacters(in: .whitespacesAndNewlines).lowercased()
    if useMethod == "pix" && !Self.isValidEmail(cleanEmail) {
      errorText = L("Digite um e-mail válido para aprovar o Pix e receber seu código vitalício.")
      return nil
    }
    loading = true
    errorText = nil
    defer { loading = false }
    await access.ensureConfig()
    // Trava anti-duplicidade: nunca cria um segundo Pix/Stripe se já existir pedido pago para este aparelho!
    if await checkPaidOrderForDevice() { return nil }
    var body: [String: Any] = ["device": access.deviceId, "hw": access.hardwareFingerprint, "platform": AccessConfig.platform, "app": AccessConfig.appVersion, "method": useMethod]
    if Self.isValidEmail(cleanEmail) {
      body["email"] = cleanEmail
      defaults.set(cleanEmail, forKey: "lume.purchase.buyerEmail")
    }
    let cleanName = LibraryStore.shared.userName.trimmingCharacters(in: .whitespacesAndNewlines)
    if !cleanName.isEmpty {
      body["name"] = cleanName
    }
    do {
      if useMethod == "pix", order == nil, let device = body["device"] as? String {
        body["originSecret"] = try await browserOrigin(device: device)
      }
      try Task.checkCancellation()
      let (status, json) = try await access.send("POST", "/api/purchase/create", body: body)
      if status == 200, (json["ok"] as? Bool) == true,
         (json["status"] as? String) == "paid",
         let c = json["code"] as? String, AccessService.normalize(c).count == 6,
         let oid = json["orderId"] as? String {
        paid(code: AccessService.normalize(c), order: oid)
        return nil
      }
      guard status == 200, (json["ok"] as? Bool) == true, let o = Self.parseOrder(json, fallbackMethod: useMethod) else {
        let m = (json["message"] as? String) ?? (status == 503 ? L("A compra ainda não está disponível. Tente de novo mais tarde.") : AccessService.defaultMessage(status))
        errorText = m
        return nil
      }
      apply(order: o, statusText: json["status"] as? String)
      return o
    } catch {
      errorText = AccessError.display(error)
      return nil
    }
  }

  private func apply(order o: PurchaseOrder, statusText: String?) {
    order = o
    selectedMethod = o.isStripe ? "stripe" : "pix"
    status = statusText.flatMap(PurchaseStatus.init(rawValue:)) ?? .pending
    priceText = o.shortPrice
    if !o.isStripe {
      defaults.set(o.shortPrice, forKey: "lume.purchase.priceText")
    }
    savePending(o)
  }

  static func parseOrder(_ j: [String: Any], fallbackMethod: String? = nil) -> PurchaseOrder? {
    guard let id = j["orderId"] as? String, !id.isEmpty else { return nil }
    let pix = j["pix"] as? [String: Any]
    let copia = (pix?["copiaECola"] as? String) ?? ""
    let url = (j["checkoutUrl"] as? String).flatMap { $0.isEmpty ? nil : $0 }
    func num(_ v: Any?) -> Double? { (v as? Double) ?? (v as? Int).map(Double.init) ?? (v as? NSNumber)?.doubleValue }
    guard !copia.isEmpty || url != nil else { return nil }
    let parsedMethod = (j["method"] as? String)?.lowercased() ?? fallbackMethod ?? (copia.isEmpty && url != nil ? "stripe" : "pix")
    return PurchaseOrder(
      orderId: id,
      amountText: (j["amountText"] as? String) ?? (parsedMethod == "stripe" ? "US$ 5.00" : "R$ 10,00"),
      plan: (j["plan"] as? String) ?? "Vitalício",
      checkoutUrl: url,
      pixKey: (pix?["key"] as? String).flatMap { $0.isEmpty ? nil : $0 },
      pixName: pix?["name"] as? String,
      copiaECola: copia,
      automatic: (pix?["automatic"] as? Bool) ?? (parsedMethod == "stripe"),
      pollSeconds: max(2, Int(num(j["pollSeconds"]) ?? (parsedMethod == "stripe" ? 3 : 5))),
      expiresAt: num(j["expiresAt"]),
      method: parsedMethod
    )
  }

  // MARK: Status / claim

  func refreshStatus() async {
    guard !debugUpgrade, let o = order else { return }
    do {
      let (code, json) = try await access.send("GET", "/api/purchase/status", query: ["order": o.orderId, "device": access.deviceId], timeout: 10)
      guard code == 200, (json["ok"] as? Bool) == true else { return }
      let st = (json["status"] as? String).flatMap(PurchaseStatus.init(rawValue:)) ?? .pending
      status = st
      message = json["message"] as? String
      switch st {
      case .paid:
        if let c = json["code"] as? String, AccessService.normalize(c).count == 6 {
          paid(code: AccessService.normalize(c), order: o.orderId)
        }
      case .canceled:
        stopPolling()
        order = nil
        savePending(nil)
      default: break
      }
    } catch {
      // rede: tenta de novo no próximo ciclo
    }
  }

  func claim() async {
    guard let o = order, !claiming else { return }
    if debugUpgrade { status = .review; message = L("Recebemos seu aviso. Assim que o pagamento for confirmado, seu código aparece aqui."); return }
    claiming = true
    errorText = nil
    defer { claiming = false }
    do {
      let (code, json) = try await access.send("POST", "/api/purchase/claim", body: ["order": o.orderId, "device": access.deviceId])
      if code == 200, (json["ok"] as? Bool) == true {
        status = PurchaseStatus(rawValue: (json["status"] as? String) ?? "review") ?? .review
        message = L("Recebemos seu aviso. Assim que o pagamento for confirmado, seu código aparece aqui.")
        Haptics.success()
      } else {
        errorText = (json["message"] as? String) ?? AccessService.defaultMessage(code)
      }
    } catch {
      errorText = AccessError.display(error)
    }
  }

  /// Pagamento confirmado: guarda o código no Keychain (não se perde se o app fechar) e abre o pop-up.
  private func paid(code: String, order id: String) {
    stopPolling()
    access.vault.set(code, for: AccessKeys.paidCode)
    order = nil
    savePending(nil)
    if access.isLifetime && access.lifetimeCode == code { access.vault.remove(AccessKeys.paidCode); return }
    Popups.shared.showUpgrade = false
    Popups.shared.present(.paid(code: code, order: id, debug: false))
  }

  /// O painel já ativou o aparelho que comprou: restore (mesmo aparelho, sem PIN) devolve o token.
  func activatePaid(code: String, order id: String?) async throws -> AccessInfo {
    let info = try await access.restoreLifetime(code: code, order: id)
    access.vault.remove(AccessKeys.paidCode)
    if let id { access.noteLifetimeOrder(id) }
    if !pinSet { pinPending = true }
    return info
  }

  // MARK: Polling (só com a tela aberta / ao voltar para o app)

  func startPolling() {
    guard !debugUpgrade, pollTask == nil, order != nil else { return }
    pollTask = Task { [weak self] in
      while !Task.isCancelled {
        await self?.refreshStatus()
        let s = self?.order?.pollSeconds ?? 5
        try? await Task.sleep(for: .seconds(s))
      }
    }
  }

  func stopPolling() {
    pollTask?.cancel()
    pollTask = nil
  }

  /// Ao abrir ou voltar para o app: verifica pedido pendente E consulta pedido pago pelo deviceId (recupera pedidos travados!).
  func resumeIfPending() async {
    if order != nil, status != .paid {
      await refreshStatus()
    }
    if !access.isLifetime {
      await checkPaidOrderForDevice()
    }
  }

  // MARK: Restaurar / transferir / PIN

  /// "Restaurar compra" no MESMO aparelho: código vitalício ou número do pedido.
  func restore(input raw: String) async throws -> AccessInfo {
    let text = raw.trimmingCharacters(in: .whitespacesAndNewlines)
    if let o = AccessService.normalizeOrder(text) { return try await access.restoreLifetime(code: nil, order: o) }
    return try await access.restoreLifetime(code: text, order: nil)
  }

  /// Cria/troca o PIN. `question`/`answer` (opcionais, juntos) cadastram a pergunta de recuperação; sem eles a pergunta
  /// antiga (local e no painel) continua como está.
  func setPin(_ pin: String, question: String? = nil, answer: String? = nil) async throws {
    let q = question?.trimmingCharacters(in: .whitespacesAndNewlines) ?? ""
    let a = answer?.trimmingCharacters(in: .whitespacesAndNewlines) ?? ""
    let withRecovery = !q.isEmpty && !a.isEmpty
    if debugPin {
      try? await Task.sleep(for: .milliseconds(700)); pinSet = true; pinPending = false; storePinHash(pin)
      if withRecovery { storeRecovery(question: q, answer: a) }
      return
    }
    guard let tok = access.token else { throw AccessError(code: "no_token", message: L("Entre com seu código antes de criar o PIN."), isDenial: true) }
    var body: [String: Any] = ["device": access.deviceId, "token": tok, "pin": pin]
    if withRecovery { body["recoveryQuestion"] = q; body["recoveryAnswer"] = a }
    let (code, json) = try await access.send("POST", "/api/purchase/pin", body: body, bearer: tok)
    guard code == 200, (json["ok"] as? Bool) != false else {
      throw AccessError(code: (json["error"] as? String) ?? "error", message: (json["message"] as? String) ?? AccessService.defaultMessage(code), isDenial: code >= 400 && code < 500)
    }
    pinSet = true
    pinPending = false
    storePinHash(pin)
    if withRecovery { storeRecovery(question: q, answer: a) }
  }

  // MARK: Pergunta de recuperação do PIN (5.3)

  /// Perguntas oferecidas (o texto em português é o que vai para o painel, igual nos dois apps).
  static let recoveryQuestions: [String] = [
    N("Qual é o nome do seu primeiro animal de estimação?"),
    N("Em que cidade você nasceu?"),
    N("Qual é a sua comida favorita?"),
    N("Qual foi o nome da sua primeira escola?"),
    N("Qual era o seu apelido de infância?"),
    N("Qual é o nome do seu melhor amigo de infância?"),
  ]

  private static let recoveryQuestionKey = "lume.purchase.recoveryQuestion"
  private static let recoveryLockKey = "lume.purchase.recoveryLockUntil"
  private static let recoveryFailKey = "lume.purchase.recoveryFails"
  private static let recoveryCardKey = "lume.purchase.recoveryCardShown"

  /// "  Bób " → "bob": sem acentos, minúsculas, sem espaços nas pontas e com espaços repetidos viram um.
  nonisolated static func normalizeAnswer(_ s: String) -> String {
    let folded = s.folding(options: [.diacriticInsensitive, .caseInsensitive], locale: Locale(identifier: "en_US_POSIX")).lowercased()
    return folded.split(whereSeparator: { $0.isWhitespace || $0.isNewline }).joined(separator: " ")
  }

  /// Mesmo padrão do `pinDigest`: SHA-256("lume|<deviceId>|rec|" + resposta normalizada).
  nonisolated static func recoveryDigest(answer: String, deviceId: String) -> String {
    let d = SHA256.hash(data: Data("lume|\(deviceId)|rec|\(normalizeAnswer(answer))".utf8))
    return d.map { String(format: "%02x", $0) }.joined()
  }

  var recoveryQuestion: String? {
    get { defaults.string(forKey: Self.recoveryQuestionKey) }
    set { if let v = newValue { defaults.set(v, forKey: Self.recoveryQuestionKey) } else { defaults.removeObject(forKey: Self.recoveryQuestionKey) } }
  }

  /// Este aparelho tem pergunta + hash da resposta e sabe conferir a resposta sozinho.
  var hasLocalRecovery: Bool { recoveryQuestion != nil && access.vault.get(AccessKeys.recoveryHash) != nil }

  /// Cartão "Cadastre uma pergunta…" aparece uma única vez (quem já tem PIN mas não tem pergunta).
  var recoveryCardPending: Bool { pinSet && canVerifyPinLocally && !hasLocalRecovery && !defaults.bool(forKey: Self.recoveryCardKey) }
  func markRecoveryCardShown() { defaults.set(true, forKey: Self.recoveryCardKey) }

  private func storeRecovery(question: String, answer: String) {
    recoveryQuestion = question
    access.vault.set(Self.recoveryDigest(answer: answer, deviceId: access.deviceId), for: AccessKeys.recoveryHash)
    defaults.removeObject(forKey: Self.recoveryFailKey)
    defaults.removeObject(forKey: Self.recoveryLockKey)
  }

  func verifyRecoveryAnswer(_ answer: String) -> Bool {
    guard let h = access.vault.get(AccessKeys.recoveryHash) else { return false }
    return h == Self.recoveryDigest(answer: answer, deviceId: access.deviceId)
  }

  /// Segundos restantes de bloqueio por erros seguidos (0 = livre).
  var recoveryLockSeconds: Int {
    let until = defaults.double(forKey: Self.recoveryLockKey)
    return until > Date().timeIntervalSince1970 ? Int((until - Date().timeIntervalSince1970).rounded(.up)) : 0
  }

  /// Confere a resposta localmente: 5 erros seguidos travam por 15 minutos. Devolve nil se acertou, ou a mensagem de erro.
  func checkLocalRecovery(_ answer: String) -> String? {
    if recoveryLockSeconds > 0 { return L("Muitas tentativas. Tente de novo em 15 minutos.") }
    if verifyRecoveryAnswer(answer) {
      defaults.removeObject(forKey: Self.recoveryFailKey)
      return nil
    }
    let fails = defaults.integer(forKey: Self.recoveryFailKey) + 1
    if fails >= 5 {
      defaults.removeObject(forKey: Self.recoveryFailKey)
      defaults.set(Date().addingTimeInterval(15 * 60).timeIntervalSince1970, forKey: Self.recoveryLockKey)
      return L("Muitas tentativas. Tente de novo em 15 minutos.")
    }
    defaults.set(fails, forKey: Self.recoveryFailKey)
    return L("Resposta incorreta.")
  }

  /// Mensagem quando o painel ainda não tem as rotas de recuperação (ou a conta não tem pergunta).
  static var noRecoveryMessage: String {
    L("Para recuperar sem o PIN, gere um código de transferência no celular antigo (Ajustes › Acesso › Transferir) ou fale com o suporte.")
  }

  /// Pergunta guardada no painel para um pedido (LM-XXXXXX) ou código. Lança `no_recovery` se não houver (ou se a rota não existir).
  func fetchRecoveryQuestion(order: String?, code: String?) async throws -> String {
    var body: [String: Any] = ["device": access.deviceId, "platform": AccessConfig.platform, "appVersion": AccessConfig.appVersion]
    if let order { body["order"] = order } else if let code { body["code"] = code }
    if debugPin, ProcessInfo.processInfo.arguments.contains("-LMDebugRecover") {
      return Self.recoveryQuestions[0]
    }
    let (status, json) = try await access.send("POST", "/api/purchase/pin/question", body: body)
    if status == 200, (json["ok"] as? Bool) != false, let q = json["question"] as? String, !q.isEmpty { return q }
    if status == 404 || status == 405 { throw AccessError(code: "no_recovery", message: Self.noRecoveryMessage, isDenial: true) }
    throw AccessError(code: (json["error"] as? String) ?? "error", message: (json["message"] as? String) ?? AccessService.defaultMessage(status), isDenial: status >= 400 && status < 500)
  }

  /// Troca o PIN respondendo a pergunta (outro celular, ou este sem pergunta local). Não transfere nada: só grava o PIN novo no painel.
  func recoverPin(order: String?, code: String?, answer: String, newPin: String) async throws {
    var body: [String: Any] = ["device": access.deviceId, "answer": answer, "newPin": newPin]
    if let order { body["order"] = order } else if let code { body["code"] = code }
    let (status, json) = try await access.send("POST", "/api/purchase/pin/recover", body: body)
    guard status == 200, (json["ok"] as? Bool) != false else {
      if status == 404 || status == 405 { throw AccessError(code: "no_recovery", message: Self.noRecoveryMessage, isDenial: true) }
      throw AccessError(code: (json["error"] as? String) ?? "error", message: (json["message"] as? String) ?? AccessService.defaultMessage(status), isDenial: status >= 400 && status < 500)
    }
  }

  /// Depois de `recoverPin` neste mesmo aparelho (acesso ativo): guarda PIN novo + a resposta já conhecida.
  func adoptRecoveredPin(_ pin: String, question: String, answer: String) {
    pinSet = true; pinPending = false
    storePinHash(pin)
    storeRecovery(question: question, answer: answer)
  }

  // MARK: Ver meu código (protegido pelo PIN)

  private func pinDigest(_ pin: String) -> String {
    let d = SHA256.hash(data: Data("lume|\(access.deviceId)|\(pin)".utf8))
    return d.map { String(format: "%02x", $0) }.joined()
  }

  private func storePinHash(_ pin: String) { access.vault.set(pinDigest(pin), for: AccessKeys.pinHash) }

  /// Este aparelho sabe conferir o PIN (foi criado/trocado aqui).
  var canVerifyPinLocally: Bool { access.vault.get(AccessKeys.pinHash) != nil }

  func verifyPin(_ pin: String) -> Bool {
    guard let h = access.vault.get(AccessKeys.pinHash) else { return false }
    return h == pinDigest(pin)
  }

  /// Código e nº do pedido guardados; se faltar o código, pede ao painel (mesmo aparelho) e salva no Keychain.
  func loadLifetimeCredentials() async throws -> (code: String, order: String?) {
    if let c = access.lifetimeCode { return (c, access.lifetimeOrder) }
    let info = try await access.restoreLifetime(code: nil, order: access.lifetimeOrder, deviceOnly: true)
    return (info.code, info.purchase ?? access.lifetimeOrder)
  }

  var debugPin: Bool { ProcessInfo.processInfo.arguments.contains("-LMDebugPin") && !access.panelAvailable }

  /// Gera o código de transferência (8 caracteres, 15 min, uso único) no aparelho antigo.
  func transferCode() async throws -> (code: String, expires: Date) {
    if ProcessInfo.processInfo.arguments.contains("-LMDebugTransfer") && !access.panelAvailable {
      try? await Task.sleep(for: .milliseconds(600))
      return ("K7M2QX4P", Date().addingTimeInterval(15 * 60))
    }
    guard let tok = access.token else { throw AccessError(code: "no_token", message: L("Entre com seu código antes de transferir."), isDenial: true) }
    let (code, json) = try await access.send("POST", "/api/purchase/transfer-code", body: ["device": access.deviceId, "token": tok], bearer: tok)
    func num(_ v: Any?) -> Double? { (v as? Double) ?? (v as? Int).map(Double.init) ?? (v as? NSNumber)?.doubleValue }
    guard code == 200, (json["ok"] as? Bool) != false,
          let t = (json["transferCode"] as? String) ?? (json["code"] as? String) else {
      throw AccessError(code: (json["error"] as? String) ?? "error", message: (json["message"] as? String) ?? AccessService.defaultMessage(code), isDenial: code >= 400 && code < 500)
    }
    var exp = Date().addingTimeInterval(15 * 60)
    if let ms = num(json["expiresAt"]), ms > 1_000_000_000_000 { exp = Date(timeIntervalSince1970: ms / 1000) }
    else if let s = num(json["expiresIn"]) { exp = Date().addingTimeInterval(s) }
    return (AccessService.normalizeTransfer(t), exp)
  }

  // MARK: Debug

  private func loadDebugOrder() {
    let id = "LM-7K3Q9X"
    let key = "d0a9a4ea-96dd-4125-b161-1d7fc83ffd1d"
    let copia = BRCode.make(key: key, name: "ADRIANO ALMEIDA", city: "BRASIL", amount: "10.00", txid: "LM7K3Q9X")
    let manual = debugManual
    var o = PurchaseOrder(orderId: id, amountText: "R$ 10,00", plan: "Vitalício",
                          checkoutUrl: manual ? "https://example.com/checkout" : nil,
                          pixKey: manual ? key : nil, pixName: manual ? "ADRIANO ALMEIDA" : "Lume Music",
                          copiaECola: copia, automatic: !manual, pollSeconds: 5, expiresAt: nil)
    if !manual { o.checkoutUrl = nil }
    order = o
    status = .pending
    priceText = o.shortPrice
  }
}

struct BetaOfferInfo: Equatable {
  var noticeId: String
  var priceCents: Int
  var priceText: String
  var regularPriceText: String
  var title: String
  var noticeMessage: String
  var expiryMessage: String
  var trialExpired: Bool
  var expiresAt: Double?
}

// MARK: - QR Code nítido (CoreImage)

enum QRCodeImage {
  static func make(_ text: String, scale: CGFloat = 12) -> UIImage? {
    let filter = CIFilter.qrCodeGenerator()
    filter.message = Data(text.utf8)
    filter.correctionLevel = "M"
    guard let out = filter.outputImage else { return nil }
    let scaled = out.samplingNearest().transformed(by: CGAffineTransform(scaleX: scale, y: scale))
    let ctx = CIContext(options: [.useSoftwareRenderer: false])
    guard let cg = ctx.createCGImage(scaled, from: scaled.extent) else { return nil }
    return UIImage(cgImage: cg)
  }
}

// MARK: - BR Code Pix (só para o modo de depuração)

enum BRCode {
  static func tlv(_ id: String, _ value: String) -> String { id + String(format: "%02d", value.count) + value }

  static func crc16(_ s: String) -> String {
    var crc: UInt16 = 0xFFFF
    for b in s.utf8 {
      crc ^= UInt16(b) << 8
      for _ in 0..<8 { crc = (crc & 0x8000) != 0 ? (crc << 1) ^ 0x1021 : crc << 1 }
    }
    return String(format: "%04X", crc)
  }

  static func make(key: String, name: String, city: String, amount: String, txid: String) -> String {
    let account = tlv("00", "br.gov.bcb.pix") + tlv("01", key)
    var p = tlv("00", "01") + tlv("01", "12") + tlv("26", account) + tlv("52", "0000") + tlv("53", "986")
    p += tlv("54", amount) + tlv("58", "BR") + tlv("59", String(name.prefix(25))) + tlv("60", String(city.prefix(15)))
    p += tlv("62", tlv("05", String(txid.prefix(25))))
    p += "6304"
    return p + crc16(p)
  }
}
