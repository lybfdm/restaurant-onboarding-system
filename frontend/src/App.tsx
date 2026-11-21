import { Link, NavLink, Route, Routes } from 'react-router-dom';
import { OperatorPicker } from './operator';
import { ActivityPage } from './pages/ActivityPage';
import { CaseDetailPage } from './pages/CaseDetailPage';
import { CaseListPage } from './pages/CaseListPage';

export function App() {
  return (
    <>
      <header className="topbar">
        <Link to="/" className="brand">Onboarding Desk</Link>
        <nav className="nav">
          <NavLink to="/" end>Cases</NavLink>
          <NavLink to="/activity">Activity</NavLink>
        </nav>
        <OperatorPicker />
      </header>
      <main>
        <Routes>
          <Route path="/" element={<CaseListPage />} />
          <Route path="/cases/:id" element={<CaseDetailPage />} />
          <Route path="/activity" element={<ActivityPage />} />
          <Route path="*" element={<div className="page"><p>Page not found. <Link to="/">Go to the Cases</Link></p></div>} />
        </Routes>
      </main>
    </>
  );
}
