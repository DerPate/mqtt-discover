import 'vanilla-cookieconsent/dist/cookieconsent.css';
import './styles/consent.css';
import * as CookieConsent from 'vanilla-cookieconsent';

const GA_MEASUREMENT_ID = 'G-N4J5QGY48M';
const deniedConsent = {
  ad_storage: 'denied',
  ad_user_data: 'denied',
  ad_personalization: 'denied',
  analytics_storage: 'denied',
};
const grantedConsent = { ...deniedConsent, analytics_storage: 'granted' };
let analyticsLoaded = false;

export function initCookieConsent() {
  window[`ga-disable-${GA_MEASUREMENT_ID}`] = true;
  const analyticsCookies = [{ name: /^_ga/ }, { name: '_gid' }];
  // The shared Google tag can also place its cookies on the parent domain.
  if (window.location.hostname.endsWith('.dominikbreu.dev')) {
    analyticsCookies.push({ name: /^_ga/, domain: '.dominikbreu.dev' }, { name: '_gid', domain: '.dominikbreu.dev' });
  }

  CookieConsent.run({
    // Keep this site's choices independent of an inherited main-site cc_cookie.
    cookie: { name: 'mqtt_discover_consent' },
    hideFromBots: false,
    guiOptions: {
      consentModal: { layout: 'box', position: 'bottom left', equalWeightButtons: true, flipButtons: false },
      preferencesModal: { layout: 'box', position: 'right', equalWeightButtons: true, flipButtons: false },
    },
    categories: {
      necessary: { enabled: true, readOnly: true },
      analytics: { enabled: false, autoClear: { cookies: analyticsCookies } },
    },
    language: {
      default: 'en',
      translations: {
        en: {
          consentModal: {
            title: 'We use cookies',
            description: 'This website uses cookies to analyze traffic and improve your experience.',
            acceptAllBtn: 'Accept all',
            acceptNecessaryBtn: 'Reject all',
            showPreferencesBtn: 'Manage preferences',
            footer: '<a href="https://dominikbreu.dev/datenschutz.html">Privacy Policy</a> <a href="https://dominikbreu.dev/impressum.html">Imprint</a>',
          },
          preferencesModal: {
            title: 'Manage cookie preferences',
            acceptAllBtn: 'Accept all',
            acceptNecessaryBtn: 'Reject all',
            savePreferencesBtn: 'Save preferences',
            closeIconLabel: 'Close modal',
            sections: [
              { title: 'Strictly Necessary cookies', description: 'Essential for the website to function.', linkedCategory: 'necessary' },
              { title: 'Analytics Cookies', description: 'These cookies help us understand how you use our website.', linkedCategory: 'analytics' },
            ],
          },
        },
      },
    },
    onConsent: updateGoogleTagConsent,
    onChange: updateGoogleTagConsent,
  });
}

function updateGoogleTagConsent({ cookie }) {
  const accepted = cookie.categories.includes('analytics');
  window[`ga-disable-${GA_MEASUREMENT_ID}`] = !accepted;
  if (accepted) {
    loadAnalytics();
  } else if (typeof window.gtag === 'function') {
    window.gtag('consent', 'update', { ...deniedConsent });
  }
}

function loadAnalytics() {
  if (analyticsLoaded) {
    window.gtag('consent', 'update', { ...grantedConsent });
    return;
  }
  analyticsLoaded = true;
  window.dataLayer = window.dataLayer || [];
  window.gtag = function gtag() { window.dataLayer.push(arguments); };
  window.gtag('consent', 'default', { ...deniedConsent });
  window.gtag('consent', 'update', { ...grantedConsent });
  window.gtag('js', new Date());
  window.gtag('config', GA_MEASUREMENT_ID);

  const script = document.createElement('script');
  script.async = true;
  script.src = `https://www.googletagmanager.com/gtag/js?id=${GA_MEASUREMENT_ID}`;
  document.head.append(script);
}
