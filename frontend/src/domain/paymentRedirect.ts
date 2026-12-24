/**
 * Where "pay" goes. An in-app path (the mock PSP page) stays in the SPA so it can return to the
 * booking; a real PSP URL is a full page load. Anything else is ignored rather than followed.
 */
export type PaymentTarget = { kind: 'route'; path: string } | { kind: 'external'; url: string }

export function paymentTarget(paymentUrl: string | null | undefined): PaymentTarget | null {
  if (!paymentUrl) return null
  if (paymentUrl.startsWith('/') && !paymentUrl.startsWith('//')) return { kind: 'route', path: paymentUrl }
  if (/^https:\/\//i.test(paymentUrl)) return { kind: 'external', url: paymentUrl }
  return null
}
