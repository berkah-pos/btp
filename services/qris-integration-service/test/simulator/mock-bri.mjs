import { createHash, createHmac, timingSafeEqual } from "node:crypto";

const TOKEN_PATH = "/snap/v1.0/access-token/b2b";
const GENERATE_PATH = "/v1.0/qr-dynamic-mpm/qr-mpm-generate-qr";
const INQUIRY_PATH = "/v1.0/qr-dynamic-mpm/qr-mpm-query";
export const SIMULATED_QR_CONTENT = "SIMULATION-ONLY-NOT-A-VALID-QRIS";

function json(payload, status = 200) {
  return new Response(JSON.stringify(payload), {
    status,
    headers: { "Content-Type": "application/json; charset=utf-8" }
  });
}

function sha256Hex(value) {
  return createHash("sha256").update(value).digest("hex");
}

function safeEqual(left, right) {
  const a = Buffer.from(String(left ?? ""));
  const b = Buffer.from(String(right ?? ""));
  return a.length === b.length && timingSafeEqual(a, b);
}

/**
 * In-process BRIAPI contract simulator.
 *
 * It only accepts the official sandbox host. It never performs network I/O.
 * Test code replaces global fetch with this handler and restores it in finally.
 */
export class MockBriApi {
  constructor({ clientKey, clientSecret, publicKey, serviceCode = "17" }) {
    this.clientKey = clientKey;
    this.clientSecret = clientSecret;
    this.publicKey = publicKey;
    this.serviceCode = serviceCode;
    this.accessToken = "mock-bri-access-token-not-valid-at-bri";
    this.sequence = 0;
    this.transactions = new Map();
    this.signatureChecks = [];
    this.calls = { token: 0, generate: 0, inquiry: 0 };
    this.nextGenerateMode = "success";
    this.nextInquiryMode = "normal";
    this.amountMismatch = false;
  }

  setPaymentStatus(referenceNo, status) {
    const transaction = this.transactions.get(referenceNo);
    if (!transaction) throw new Error("Simulator transaction not found.");
    transaction.status = String(status);
  }

  setAmountMismatch(enabled = true) {
    this.amountMismatch = enabled;
  }

  setNextGenerateMode(mode) {
    this.nextGenerateMode = mode;
  }

  setNextInquiryMode(mode) {
    this.nextInquiryMode = mode;
  }

  async fetch(input, init = {}) {
    const url = new URL(typeof input === "string" ? input : input.url);
    if (url.hostname !== "sandbox.partner.api.bri.co.id") {
      throw new Error("Mock BRI simulator blocked a non-sandbox network request.");
    }

    const headers = new Headers(init.headers);
    const bodyText = init.body ?? "";
    let body = {};
    try { body = bodyText ? JSON.parse(bodyText) : {}; } catch {
      return json({ responseCode: "4007301", responseMessage: "Invalid JSON" }, 400);
    }

    if (init.method !== "POST" || headers.get("Content-Type") !== "application/json") {
      return json({ responseCode: "4007300", responseMessage: "Invalid request" }, 400);
    }

    if (url.pathname === TOKEN_PATH) return this.#accessToken(headers, body);
    if (url.pathname === GENERATE_PATH) return this.#generateQr(headers, body, bodyText);
    if (url.pathname === INQUIRY_PATH) return this.#inquiry(headers, body, bodyText);
    return json({ responseCode: "4040000", responseMessage: "Unknown mock endpoint" }, 404);
  }

  async #accessToken(headers, body) {
    this.calls.token += 1;
    const clientKey = headers.get("X-CLIENT-KEY") ?? "";
    const timestamp = headers.get("X-TIMESTAMP") ?? "";
    const signature = headers.get("X-SIGNATURE") ?? "";
    let valid = false;

    try {
      const validTimestamp = Number.isFinite(Date.parse(timestamp)) &&
        new Date(timestamp).toISOString() === timestamp;
      const message = clientKey + "|" + timestamp;
      valid = clientKey === this.clientKey &&
        validTimestamp &&
        body.grantType === "client_credentials" &&
        await crypto.subtle.verify(
          "RSASSA-PKCS1-v1_5",
          this.publicKey,
          Uint8Array.from(atob(signature), character => character.charCodeAt(0)),
          new TextEncoder().encode(message)
        );
    } catch {
      valid = false;
    }

    this.signatureChecks.push({ type: "RSA-SHA256", valid });
    if (!valid) {
      return json({ responseCode: "4017300", responseMessage: "Invalid mock signature" }, 401);
    }
    return json({
      responseCode: "2005200",
      accessToken: this.accessToken,
      tokenType: "BearerToken",
      expiresIn: "899"
    });
  }

  async #verifySignedRequest(path, headers, bodyText) {
    const token = (headers.get("Authorization") ?? "").replace(/^Bearer /, "");
    const timestamp = headers.get("X-TIMESTAMP") ?? "";
    const signature = headers.get("X-SIGNATURE") ?? "";
    const partnerId = headers.get("X-PARTNER-ID") ?? "";
    const channelId = headers.get("CHANNEL-ID") ?? "";
    const externalId = headers.get("X-EXTRENAL-ID") ?? headers.get("X-EXTERNAL-ID") ?? "";
    const payloadHash = sha256Hex(bodyText);
    const stringToSign = "POST:" + path + ":" + token + ":" + payloadHash + ":" + timestamp;
    const expected = createHmac("sha512", this.clientSecret).update(stringToSign).digest("hex");
    const valid = token === this.accessToken &&
      partnerId.length === 36 &&
      channelId.length === 5 &&
      /^\\d{36}$/.test(externalId) &&
      Number.isFinite(Date.parse(timestamp)) &&
      safeEqual(signature, expected);

    this.signatureChecks.push({ type: "HMAC-SHA512", valid });
    return valid;
  }

  async #generateQr(headers, body, bodyText) {
    this.calls.generate += 1;
    if (!await this.#verifySignedRequest(GENERATE_PATH, headers, bodyText)) {
      return json({ responseCode: "4017300", responseMessage: "Invalid mock signature" }, 401);
    }

    const mode = this.nextGenerateMode;
    this.nextGenerateMode = "success";
    const amountValue = body.amount?.value;
    const amountMatch = typeof amountValue === "string" && /^\\d+\\.\\d{2}$/.test(amountValue);
    if (!body.partnerReferenceNo || !body.merchantId || !body.terminalId ||
        body.amount?.currency !== "IDR" || !amountMatch) {
      return json({ responseCode: "4007301", responseMessage: "Invalid Generate QR payload" }, 400);
    }

    const referenceNo = String(409676201434 + this.sequence++).padStart(12, "0");
    const transaction = {
      referenceNo,
      partnerReferenceNo: body.partnerReferenceNo,
      amountValue,
      terminalId: body.terminalId,
      serviceCode: this.serviceCode,
      status: "03"
    };
    this.transactions.set(referenceNo, transaction);

    if (mode === "timeout-after-create") {
      throw new TypeError("Simulated network timeout after mock BRI accepted Generate QR.");
    }

    if (mode === "unrecognized-response") {
      return json({
        responseCode: "500000",
        responseMessage: "Simulated unrecognized response",
        partnerReferenceNo: body.partnerReferenceNo,
        qrContent: SIMULATED_QR_CONTENT,
        referenceNo
      });
    }

    return json({
      responseCode: "2004700",
      responseMessage: "Successful",
      partnerReferenceNo: body.partnerReferenceNo,
      qrContent: mode === "invalid-qr" ? "X" : SIMULATED_QR_CONTENT,
      referenceNo
    });
  }

  async #inquiry(headers, body, bodyText) {
    this.calls.inquiry += 1;
    if (!await this.#verifySignedRequest(INQUIRY_PATH, headers, bodyText)) {
      return json({ responseCode: "4017300", responseMessage: "Invalid mock signature" }, 401);
    }

    if (this.nextInquiryMode === "server-error") {
      this.nextInquiryMode = "normal";
      return json({ responseCode: "500000", responseMessage: "Simulated BRI server error" }, 500);
    }

    const transaction = this.transactions.get(body.originalReferenceNo);
    if (!transaction) {
      return json({
        responseCode: "2005100",
        responseMessage: "Successful",
        originalReferenceNo: body.originalReferenceNo,
        serviceCode: body.serviceCode ?? this.serviceCode,
        latestTransactionStatus: "07",
        transactionStatusDesc: "Not found",
        amount: { value: "0.00", currency: "IDR" },
        terminalId: body.additionalInfo?.terminalId ?? ""
      });
    }

    const amount = this.amountMismatch
      ? (Number(transaction.amountValue) + 1).toFixed(2)
      : transaction.amountValue;

    return json({
      responseCode: "2005100",
      responseMessage: "Successful",
      originalReferenceNo: transaction.referenceNo,
      serviceCode: transaction.serviceCode,
      latestTransactionStatus: transaction.status,
      transactionStatusDesc: ({
        "00": "Successfully",
        "01": "Initiated",
        "02": "Paying",
        "03": "Pending",
        "04": "Refunded",
        "05": "Canceled",
        "06": "Failed",
        "07": "Not found"
      })[transaction.status] ?? "Unknown",
      amount: { value: amount, currency: "IDR" },
      terminalId: transaction.terminalId
    });
  }
}
