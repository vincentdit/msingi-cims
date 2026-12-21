import { lazy, Suspense, useEffect, type ReactNode } from 'react';
import { watchTables } from './components/phoneLayout';
import { Navigate, Route, Routes } from 'react-router-dom';
import { Loading } from './components/common';
import { RequireAuth } from './auth/session';
import PortalLayout from './components/PortalLayout';
import { TracerSurveyPage, WorkplaceAssessmentPage } from './pages/portal/PublicForms';
import { ForgotPasswordPage, LoginPage, RegisterPage, VerifyPage } from './pages/portal/AuthPages';
import HomePage from './pages/portal/HomePage';
import DocumentVerifyPage from './pages/portal/VerifyPage';

// Each part of CIMS is its own bundle, fetched when first opened: an applicant on a phone does not download the back-office.
const StaffApp = lazy(() => import('./apps/StaffApp'));
const StudentApp = lazy(() => import('./apps/StudentApp'));
const PlatformApp = lazy(() => import('./apps/PlatformApp'));
const FamilyApp = lazy(() => import('./apps/FamilyApp'));
const ApplicationPage = lazy(() => import('./pages/applicant/ApplicationPage'));
const HelpPage = lazy(() => import('./pages/portal/HelpPage'));
const EnrolPage = lazy(() => import('./pages/portal/EnrolPage'));
const ProgrammePage = lazy(() => import('./pages/portal/ProgrammePage'));
const AlmanacPublicPage = lazy(() => import('./pages/portal/PublishedPages').then((m) => ({ default: m.AlmanacPublicPage })));
const OrganisationPublicPage = lazy(() => import('./pages/portal/PublishedPages').then((m) => ({ default: m.OrganisationPublicPage })));
const DocumentsPublicPage = lazy(() => import('./pages/portal/PublishedPages').then((m) => ({ default: m.DocumentsPublicPage })));

function Lazy({ children }: { children: ReactNode }) {
  return <Suspense fallback={<Loading />}>{children}</Suspense>;
}

export default function App() {
  // b318: list tables read as cards on a phone
  useEffect(() => watchTables(), []);
  return (
    <Routes>
      <Route element={<PortalLayout />}>
        <Route index element={<HomePage />} />
        <Route path="register" element={<RegisterPage />} />
        <Route path="verify-phone" element={<VerifyPage />} />
        <Route path="login" element={<LoginPage />} />
        <Route path="forgot-password" element={<ForgotPasswordPage />} />
        <Route path="verify" element={<DocumentVerifyPage />} />
        <Route path="verify/:code" element={<DocumentVerifyPage />} />
        <Route path="ipt-assessment/:token" element={<WorkplaceAssessmentPage />} />
        <Route path="survey/:token" element={<TracerSurveyPage />} />
        <Route path="programmes/:code" element={<Lazy><ProgrammePage /></Lazy>} />
        <Route path="help" element={<Lazy><HelpPage /></Lazy>} />
        <Route path="enrol" element={<Lazy><EnrolPage /></Lazy>} />
        <Route path="almanac" element={<Lazy><AlmanacPublicPage /></Lazy>} />
        <Route path="organisation" element={<Lazy><OrganisationPublicPage /></Lazy>} />
        <Route path="documents" element={<Lazy><DocumentsPublicPage /></Lazy>} />
        <Route path="application" element={<RequireAuth realm="applicant"><Lazy><ApplicationPage /></Lazy></RequireAuth>} />
      </Route>
      <Route path="student/*" element={<Lazy><StudentApp /></Lazy>} />
      <Route path="platform/*" element={<Lazy><PlatformApp /></Lazy>} />
      <Route path="family/*" element={<Lazy><FamilyApp /></Lazy>} />
      <Route path="staff/*" element={<Lazy><StaffApp /></Lazy>} />
      <Route path="*" element={<Navigate to="/" replace />} />
    </Routes>
  );
}
