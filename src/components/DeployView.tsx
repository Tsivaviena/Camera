import { useState } from 'react';
import { Copy, Check, Download } from 'lucide-react';
import {
  isValidAndroidPackageName,
  generatePrivAppXml,
  generateHiddenApiXml,
  generateModuleProp,
} from '../utils/tucanaOptics';

export function DeployView() {
  const [pkg, setPkg] = useState('com.android.camera');
  const [version, setVersion] = useState('1.0.0');
  const [previewTab, setPreviewTab] = useState<'privapp' | 'hiddenapi' | 'prop'>('privapp');
  const [copied, setCopied] = useState(false);

  const isPkgValid = isValidAndroidPackageName(pkg);
  const currentContent =
    previewTab === 'privapp'
      ? generatePrivAppXml(pkg)
      : previewTab === 'hiddenapi'
        ? generateHiddenApiXml(pkg)
        : generateModuleProp(pkg, version);
  const currentFilename =
    previewTab === 'privapp'
      ? 'privapp-permissions-tucanacam.xml'
      : previewTab === 'hiddenapi'
        ? 'tucanacam-hiddenapi.xml'
        : 'module.prop';

  const handleCopy = async () => {
    try {
      await navigator.clipboard.writeText(currentContent);
      setCopied(true);
      setTimeout(() => setCopied(false), 1800);
    } catch {
      setCopied(false);
    }
  };

  const handleDownload = () => {
    const blob = new Blob([currentContent], { type: 'text/plain;charset=utf-8' });
    const url = URL.createObjectURL(blob);
    const a = document.createElement('a');
    a.href = url;
    a.download = currentFilename;
    a.click();
    URL.revokeObjectURL(url);
  };

  return (
    <section className="space-y-10" aria-label="Guide GitHub Actions et générateur de module Magisk">
      <div className="border-b border-white/[0.08] pb-6">
        <h1 className="text-3xl font-semibold tracking-tight text-neutral-100">
          Compilation GitHub Actions & module Magisk
        </h1>
        <p className="mt-2 text-sm leading-relaxed text-neutral-400 max-w-2xl">
          Le workflow <span className="font-mono text-neutral-200">.github/workflows/build-apk.yml</span> compile automatiquement l’APK debug, l’APK release non signé et l’archive <span className="font-mono text-neutral-200">tucanacam-magisk.zip</span> à chaque push sur GitHub.
        </p>
      </div>

      {/* 3-step pipeline */}
      <div className="grid grid-cols-1 md:grid-cols-3 gap-6 border-b border-white/[0.08] pb-10">
        <div className="space-y-2">
          <h2 className="text-sm font-semibold text-[#E5A032]">01. Pousser vers GitHub</h2>
          <p className="text-sm leading-relaxed text-neutral-300">
            Synchronisez ce dépôt vers GitHub. Aucun binaire <span className="font-mono text-neutral-200">gradlew.jar</span> n’est requis : GitHub Actions télécharge directement Gradle 8.11.1, Java 17 et Android SDK 35.
          </p>
        </div>
        <div className="space-y-2">
          <h2 className="text-sm font-semibold text-[#E5A032]">02. Récupérer les artefacts</h2>
          <p className="text-sm leading-relaxed text-neutral-300">
            Dans l’onglet Actions, téléchargez l’APK standalone pour tester immédiatement en mode Public, ou le zip Magisk pour activer <span className="font-mono text-neutral-200">priv-app</span> et la liste blanche <span className="font-mono text-neutral-200">hiddenapi</span>.
          </p>
        </div>
        <div className="space-y-2">
          <h2 className="text-sm font-semibold text-[#E5A032]">03. Exporter le diagnostic HAL</h2>
          <p className="text-sm leading-relaxed text-neutral-300">
            Dans TucanaCam sur le téléphone, ouvrez l’icône Info puis Exporter JSON pour obtenir exactement les <span className="font-mono text-neutral-200">sessionType</span> acceptés ou refusés sur votre ROM Android 16.
          </p>
        </div>
      </div>

      {/* Interactive Magisk XML customizer */}
      <div className="grid grid-cols-1 lg:grid-cols-12 gap-8 items-start">
        <div className="lg:col-span-4 space-y-5 bg-[#12161C] border border-white/[0.08] rounded-xl p-6">
          <h2 className="text-base font-semibold text-neutral-100">
            Personnaliser la config Magisk
          </h2>

          <div className="space-y-1.5">
            <label htmlFor="pkg-input" className="block text-xs font-medium text-neutral-300">
              Identifiant de package Android
            </label>
            <input
              id="pkg-input"
              type="text"
              value={pkg}
              onChange={(e) => setPkg(e.target.value)}
              className={`w-full rounded-lg bg-[#0B0D10] border px-3 py-2 text-xs font-mono text-neutral-100 focus:outline-none ${
                isPkgValid
                  ? 'border-white/[0.12] focus:border-[#E5A032]'
                  : 'border-red-500/80 focus:border-red-400'
              }`}
            />
            {!isPkgValid && (
              <p className="text-[11px] text-red-400">
                Format invalide (ex. com.tucana.camera).
              </p>
            )}
          </div>

          <div className="space-y-1.5">
            <label htmlFor="ver-input" className="block text-xs font-medium text-neutral-300">
              Version du module
            </label>
            <input
              id="ver-input"
              type="text"
              value={version}
              onChange={(e) => setVersion(e.target.value)}
              className="w-full rounded-lg bg-[#0B0D10] border border-white/[0.12] px-3 py-2 text-xs font-mono text-neutral-100 focus:outline-none focus:border-[#E5A032]"
            />
          </div>

          <p className="text-xs leading-relaxed text-neutral-400">
            Remarque honnête : changer le nom de package dans Magisk doit correspondre à <span className="font-mono text-neutral-200">applicationId</span> dans <span className="font-mono text-neutral-200">android-app/app/build.gradle.kts</span>.
          </p>
        </div>

        <div className="lg:col-span-8 bg-[#12161C] border border-white/[0.08] rounded-xl overflow-hidden">
          <div className="flex flex-wrap items-center justify-between gap-3 px-4 py-3 border-b border-white/[0.08] bg-[#161B23]">
            <div className="inline-flex items-center gap-1 rounded-md bg-[#0B0D10] p-1 border border-white/[0.06]">
              {(
                [
                  { id: 'privapp', label: 'privapp-permissions' },
                  { id: 'hiddenapi', label: 'hiddenapi.xml' },
                  { id: 'prop', label: 'module.prop' },
                ] as const
              ).map((t) => (
                <button
                  key={t.id}
                  onClick={() => setPreviewTab(t.id)}
                  className={`px-2.5 py-1 text-xs font-medium rounded transition-colors whitespace-nowrap shrink-0 ${
                    previewTab === t.id ? 'bg-[#E5A032] text-[#0B0D10]' : 'text-neutral-300 hover:text-white'
                  }`}
                >
                  {t.label}
                </button>
              ))}
            </div>

            <div className="flex items-center gap-2 shrink-0">
              <button
                onClick={handleCopy}
                disabled={!isPkgValid}
                className="inline-flex items-center gap-1.5 px-3 py-1.5 text-xs font-medium rounded-md border border-white/[0.1] bg-[#0B0D10] text-neutral-200 hover:border-white/25 disabled:opacity-40 whitespace-nowrap shrink-0"
              >
                {copied ? <Check className="w-3.5 h-3.5 text-emerald-400" /> : <Copy className="w-3.5 h-3.5" />}
                <span>{copied ? 'Copié' : 'Copier'}</span>
              </button>
              <button
                onClick={handleDownload}
                disabled={!isPkgValid}
                className="inline-flex items-center gap-1.5 px-3 py-1.5 text-xs font-medium rounded-md bg-[#E5A032] text-[#0B0D10] hover:bg-[#efae42] disabled:opacity-40 whitespace-nowrap shrink-0"
              >
                <Download className="w-3.5 h-3.5" />
                <span>Télécharger</span>
              </button>
            </div>
          </div>

          <pre className="p-4 text-[12px] leading-relaxed font-mono text-neutral-200 overflow-auto max-h-[420px] bg-[#0B0D10]">
            <code>{currentContent}</code>
          </pre>
        </div>
      </div>
    </section>
  );
}
