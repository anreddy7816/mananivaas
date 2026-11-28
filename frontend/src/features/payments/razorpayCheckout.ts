/**
 * Razorpay Standard Checkout (hosted by Razorpay; card/UPI details never touch our servers).
 * Documented script: https://checkout.razorpay.com/v1/checkout.js. The handler's signature is sent to our
 * server, which verifies it and then fetches the payment from Razorpay; the order page keeps showing
 * "waiting for confirmation" until the server has recorded a verified capture (spec §7). We pass no payer
 * details (prefill) to avoid sharing personal data.
 */
const SCRIPT_URL = 'https://checkout.razorpay.com/v1/checkout.js';

interface RazorpayResponse {
  razorpay_payment_id?: string;
  razorpay_order_id?: string;
  razorpay_signature?: string;
}

interface RazorpayInstance {
  open(): void;
  on(event: 'payment.failed', handler: () => void): void;
}

declare global {
  interface Window {
    Razorpay?: new (options: Record<string, unknown>) => RazorpayInstance;
  }
}

let loading: Promise<void> | null = null;

function loadScript(): Promise<void> {
  if (window.Razorpay) return Promise.resolve();
  if (!loading) {
    loading = new Promise<void>((resolve, reject) => {
      const s = document.createElement('script');
      s.src = SCRIPT_URL;
      s.async = true;
      s.onload = () => resolve();
      s.onerror = () => {
        loading = null;
        reject(new Error('checkout script failed to load'));
      };
      document.head.appendChild(s);
    });
  }
  return loading;
}

export interface RazorpayCheckoutFields {
  keyId: string;
  checkoutRef: string; // Razorpay order id
  amountPaise: string;
  currency: string;
  name: string;
}

/**
 * Opens Checkout. {@code onReturn} receives the payment id and signature (or nothing if the payer closed
 * the window); either way the caller sends the payer to the server-confirmed order page.
 */
export async function openRazorpayCheckout(
  fields: RazorpayCheckoutFields,
  onReturn: (r: { paymentId: string; signature: string } | null) => void,
): Promise<void> {
  await loadScript();
  if (!window.Razorpay) throw new Error('checkout unavailable');
  let done = false;
  const finish = (r: { paymentId: string; signature: string } | null) => {
    if (!done) {
      done = true;
      onReturn(r);
    }
  };
  const rzp = new window.Razorpay({
    key: fields.keyId,
    amount: Number(fields.amountPaise), // integer paise from the server; display/transport only, no arithmetic
    currency: fields.currency,
    name: fields.name,
    order_id: fields.checkoutRef,
    handler: (resp: RazorpayResponse) => {
      finish(resp.razorpay_payment_id && resp.razorpay_signature
        ? { paymentId: resp.razorpay_payment_id, signature: resp.razorpay_signature }
        : null);
    },
    modal: { ondismiss: () => finish(null) },
  });
  rzp.on('payment.failed', () => {
    // Razorpay keeps the modal open for retries; the server learns the outcome via webhook.
  });
  rzp.open();
}
