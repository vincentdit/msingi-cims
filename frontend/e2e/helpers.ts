import { expect, type Page } from '@playwright/test';

/** Demo accounts seeded by the backend's dev profile (README › Demo data). */
export const STAFF_PASSWORD: Record<string, string> = {
  admin: 'Admin@2026', bursar: 'Bursar@2026', registry: 'Registry@2026', exams: 'Exams@2026', lecturer: 'Lecturer@2026', academic: 'Academic@2026',
};
/** The student made by global-setup.ts (signs in with the mobile number). */
export const STUDENT = {
  get login() { return process.env.E2E_STUDENT_LOGIN ?? '0754990004'; },
  get password() { return process.env.E2E_STUDENT_PASSWORD ?? 'Kifaru#Mto47'; },
};

/** Fails the test on any uncaught error in the page. */
export function watchErrors(page: Page): string[] {
  const errors: string[] = [];
  // WebKit reports "Importing a module script failed." when a script load is cut short by the next navigation; a page
  // whose code really failed to load is still caught by expectPageWorks (blank page or the error screen).
  // b416: likewise WebKit reports "Fetch API cannot load …/api/… due to access control checks." for a request still in flight
  // when the test moves to the next page (seen on /api/finance/dashboard and /sw-assets.json): the request was cut short, not refused.
  page.on('pageerror', (e) => {
    if (/^Importing a module script failed\.?$/.test(e.message)) return;
    if (/due to access control checks\.?$/.test(e.message) && /127\.0\.0\.1|localhost/.test(e.message)) return;
    errors.push(e.message);
  });
  return errors;
}

export async function staffSignIn(page: Page, user: keyof typeof STAFF_PASSWORD | string, language: 'en' | 'sw' = 'en') {
  // b431: the language is stored from a plain file of the same address, not from the running app: reloading the app straight
  // after made WebKit report an error from the page being thrown away ("undefined is not an object (evaluating 'e[t]')")
  await page.goto('/sw.js');
  await page.evaluate((l) => localStorage.setItem('cims.lang', l), language);
  await page.goto('/staff/login');
  await page.getByLabel(language === 'sw' ? 'Jina la mtumiaji' : 'Username').fill(user);
  await page.locator('input[type=password]').fill(STAFF_PASSWORD[user]);
  await page.getByRole('button', { name: language === 'sw' ? 'Ingia' : 'Sign in' }).click();
  await expect(page.getByRole('navigation', { name: language === 'sw' ? 'Menyu kuu' : 'Main menu' })).toBeVisible();
}

export async function studentSignIn(page: Page) {
  await page.goto('/student/login');
  // b403: the field reads "Registration no., phone or index no." since the student sign-in took index numbers too
  await page.getByLabel(/^Registration no\./).fill(STUDENT.login);
  await page.locator('input[type=password]').fill(STUDENT.password);
  await page.getByRole('button', { name: 'Sign in' }).click();
  // signed in: the sign-in form is gone and the portal shows the student's registration number
  await expect(page.getByRole('button', { name: 'Sign in' })).toHaveCount(0);
  await expect(page.getByText(/DEMO\/NTA\d\/\d{2}\/\d{4}/).first()).toBeVisible();
}

/** No error screen and some content. */
export async function expectPageWorks(page: Page) {
  await page.waitForLoadState('networkidle');
  const body = await page.locator('body').innerText();
  expect(body).not.toMatch(/Something went wrong|Kuna hitilafu|Unexpected Application Error/);
  expect(body.trim().length).toBeGreaterThan(20);
}
