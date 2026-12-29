import GroupsPage from '../pages/platform/GroupsPage';
/** The platform part of CIMS, loaded only when someone opens it (keeps the admission portal small on phones). */
import PlatformSuggestionsPage from '../pages/platform/SuggestionsPage';
import { Navigate, Route, Routes } from 'react-router-dom';
import { RequireAuth } from '../auth/session';
import PlatformLayout from '../pages/platform/PlatformLayout';
import { PlatformLoginPage, PlatformPasswordPage } from '../pages/platform/PlatformAuth';
import { InstitutionDetailPage, InstitutionsPage, OnboardPage } from '../pages/platform/InstitutionPages';
import { IntegrationsPage, OverviewPage, PlatformAuditPage } from '../pages/platform/PlatformPages';
import { MyAccountPage, PlatformUsersPage } from '../pages/platform/PlatformUsersPages';
import { SchoolsPage } from '../pages/platform/SchoolsPage';
import { CataloguePage } from '../pages/platform/CataloguePages';
import { SupportPage, SupportTicketPage } from '../pages/platform/SupportPages';
import { BillingInvoicePage, BillingPage } from '../pages/platform/BillingPages';
import { SmsPage } from '../pages/platform/SmsPages';
import { CashBookPage } from '../pages/platform/CashBookPage';
import { UsagePage } from '../pages/platform/UsagePage';
import { PlatformExecutivePage } from '../pages/platform/ExecutivePage';
import StandardsOverviewPage from '../pages/platform/StandardsOverviewPage';

export default function PlatformApp() {
  return (
    <Routes>
      <Route path="login" element={<PlatformLoginPage />} />
      <Route element={<RequireAuth realm="platform"><PlatformLayout /></RequireAuth>}>
        <Route index element={<OverviewPage />} />
        <Route path="institutions" element={<InstitutionsPage />} />
        <Route path="institutions/new" element={<OnboardPage />} />
        <Route path="institutions/:id" element={<InstitutionDetailPage />} />
        <Route path="nactvet" element={<CataloguePage />} />
        <Route path="integrations" element={<IntegrationsPage />} />
        <Route path="billing" element={<BillingPage />} />
        <Route path="books" element={<CashBookPage />} />
        <Route path="usage" element={<UsagePage />} />
        <Route path="executive" element={<PlatformExecutivePage />} />
        <Route path="standards" element={<StandardsOverviewPage />} />
        <Route path="billing/invoices/:id" element={<BillingInvoicePage />} />
        <Route path="sms" element={<SmsPage />} />
        <Route path="support" element={<SupportPage />} />
        <Route path="suggestions" element={<PlatformSuggestionsPage />} />
        <Route path="groups" element={<GroupsPage />} />
        <Route path="support/:id" element={<SupportTicketPage />} />
        <Route path="users" element={<PlatformUsersPage />} />
        <Route path="account" element={<MyAccountPage />} />
        <Route path="schools" element={<SchoolsPage />} />
        <Route path="audit" element={<PlatformAuditPage />} />
        <Route path="password" element={<PlatformPasswordPage />} />
      </Route>
      <Route path="*" element={<Navigate to="/platform" replace />} />
    </Routes>
  );
}
