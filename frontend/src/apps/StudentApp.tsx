/** The student part of CIMS, loaded only when someone opens it (keeps the admission portal small on phones). */
import { ManualDownloads } from '../components/ManualDownloads';
import { PublishedAlmanac, TraineeDocuments } from '../pages/portal/PublishedPages';
import HelpCentre from '../components/helpdesk/HelpCentre';
import HelpHero from '../components/helpdesk/HelpHero';
import { useState } from 'react';
import { useTranslation } from 'react-i18next';
import { MANAGEMENT_CATEGORIES, SuggestionsBox } from '../components/SuggestionsBox';
import { Typography } from '@mui/material';
import { Navigate, Route, Routes } from 'react-router-dom';
import { RequireAuth } from '../auth/session';
import StudentLayout from '../components/StudentLayout';
import { StudentFees, StudentHome, StudentLoginPage, StudentNotices, StudentProfilePage } from '../pages/student/StudentPages';
import SemesterRegistrationPage from '../pages/student/SemesterRegistrationPage';
import StudentResultsPage from '../pages/student/StudentResultsPage';
import CheckInPage from '../pages/student/CheckInPage';
import StudentWelcomePage from '../pages/student/StudentWelcomePage';
import StudentTimetablePage from '../pages/student/StudentTimetablePage';

import { StudentLibraryPage, StudentModulePage, StudentModulesPage } from '../pages/student/StudentStudyPages';
import { StudentEvaluationsPage, StudentWelfarePage } from '../pages/student/StudentWelfarePages';
/** b361: the student's Help: the same page as the portal's, with the student's manual and requests. */
function StudentHelp() {
  const { t } = useTranslation();
  const [query, setQuery] = useState('');
  return (
    <>
      <HelpHero query={query} onQuery={setQuery} subtitle={t('helpPage.subStudent')} />
      <ManualDownloads kinds={['student']} realm="student" />
      <HelpCentre mode="student" query={query} />
    </>
  );
}

export default function StudentApp() {
  return (
    <Routes>
      <Route path="login" element={<StudentLoginPage />} />
      <Route path="welcome/:token" element={<StudentWelcomePage />} />
      <Route element={<RequireAuth realm="student"><StudentLayout /></RequireAuth>}>
        <Route index element={<StudentHome />} />
        <Route path="register" element={<SemesterRegistrationPage />} />
        <Route path="timetable" element={<StudentTimetablePage />} />
        <Route path="results" element={<StudentResultsPage />} />
        <Route path="check-in" element={<CheckInPage />} />
        <Route path="fees" element={<StudentFees />} />
        <Route path="modules" element={<StudentModulesPage />} />
        <Route path="modules/:id" element={<StudentModulePage />} />
        <Route path="library" element={<StudentLibraryPage />} />
        <Route path="evaluations" element={<StudentEvaluationsPage />} />
        <Route path="welfare" element={<StudentWelfarePage />} />
        <Route path="notices" element={<StudentNotices />} />
        <Route path="almanac" element={<PublishedAlmanac realm="student" />} />
        <Route path="documents" element={<TraineeDocuments />} />
        <Route path="profile" element={<StudentProfilePage />} />
        <Route path="suggestions" element={<>
          <Typography variant="h5" component="h1" sx={{ mb: 2 }}>Suggestions</Typography>
          <SuggestionsBox realm="student" sendPath="/api/suggestions" listPath="/api/suggestions/mine" categories={MANAGEMENT_CATEGORIES} allowAnonymous
            to="the college's management"
            intro="Suggest how the college could do better: teaching, rooms, services, hostels, anything. Management reads every suggestion and answers here. Tick the box if you prefer your name not to be shown." />
        </>} />
        <Route path="help" element={<StudentHelp />} />
      </Route>
      <Route path="*" element={<Navigate to="/student" replace />} />
    </Routes>
  );
}
