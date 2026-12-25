import { useEffect, useState } from "react";
import { Footer } from "./components/Footer.tsx";
import { Header } from "./components/Header.tsx";
import { normalizeRoute, type AppRoute } from "./lib/router.ts";
import { InstallPage } from "./pages/InstallPage.tsx";
import { LandingPage } from "./pages/LandingPage.tsx";

export function App() {
  const [route, setRoute] = useState<AppRoute>(() =>
    normalizeRoute(window.location.pathname)
  );

  useEffect(() => {
    const syncRoute = () => {
      setRoute(normalizeRoute(window.location.pathname));
    };

    window.addEventListener("popstate", syncRoute);

    if (window.location.hash) {
      const targetId = window.location.hash.slice(1);
      requestAnimationFrame(() => {
        document.getElementById(targetId)?.scrollIntoView({ behavior: "smooth" });
      });
    }

    return () => window.removeEventListener("popstate", syncRoute);
  }, []);

  return (
    <div className="app-shell">
      <Header route={route} />
      <main className="app-main">
        {route === "/install" ? <InstallPage /> : <LandingPage />}
      </main>
      <Footer route={route} />
    </div>
  );
}

export default App;
