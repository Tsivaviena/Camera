import { useMemo, useState } from 'react';
import { Copy, Check, Download, Search } from 'lucide-react';
import { PROJECT_FILES, type ProjectFileEntry } from '../data/projectFiles';

export function CodeExplorerView() {
  const [query, setQuery] = useState('');
  const [selectedPath, setSelectedPath] = useState(PROJECT_FILES[0].path);
  const [copied, setCopied] = useState(false);

  const filtered = useMemo(() => {
    const q = query.trim().toLowerCase();
    if (!q) return PROJECT_FILES;
    return PROJECT_FILES.filter(
      (f) =>
        f.path.toLowerCase().includes(q) ||
        f.summary.toLowerCase().includes(q) ||
        f.group.toLowerCase().includes(q)
    );
  }, [query]);

  const activeFile: ProjectFileEntry =
    filtered.find((f) => f.path === selectedPath) ?? filtered[0] ?? PROJECT_FILES[0];

  const grouped = useMemo(() => {
    const map = new Map<string, ProjectFileEntry[]>();
    filtered.forEach((f) => {
      const list = map.get(f.group) ?? [];
      list.push(f);
      map.set(f.group, list);
    });
    return Array.from(map.entries());
  }, [filtered]);

  const handleCopy = async () => {
    try {
      await navigator.clipboard.writeText(activeFile.content);
      setCopied(true);
      setTimeout(() => setCopied(false), 1800);
    } catch {
      setCopied(false);
    }
  };

  const handleDownload = () => {
    const blob = new Blob([activeFile.content], { type: 'text/plain;charset=utf-8' });
    const url = URL.createObjectURL(blob);
    const a = document.createElement('a');
    a.href = url;
    a.download = activeFile.path.split('/').pop() || 'file.txt';
    a.click();
    URL.revokeObjectURL(url);
  };

  const lineCount = activeFile.content.split('\n').length;

  return (
    <section className="space-y-6" aria-label="Explorateur des fichiers Android et GitHub Actions">
      <div className="border-b border-white/[0.08] pb-5 flex flex-col gap-3 md:flex-row md:items-end md:justify-between">
        <div>
          <h1 className="text-3xl font-semibold tracking-tight text-neutral-100">
            Code source Android inclus dans le dépôt
          </h1>
          <p className="mt-1.5 text-sm text-neutral-400">
            {PROJECT_FILES.length} fichiers réels prêts à être poussés sur GitHub et compilés automatiquement via GitHub Actions.
          </p>
        </div>

        <div className="relative w-full md:w-72">
          <Search className="w-4 h-4 text-neutral-500 absolute left-3 top-1/2 -translate-y-1/2 pointer-events-none" />
          <label htmlFor="file-search" className="sr-only">
            Rechercher un fichier
          </label>
          <input
            id="file-search"
            type="text"
            value={query}
            onChange={(e) => setQuery(e.target.value)}
            placeholder="Filtrer les fichiers..."
            className="w-full rounded-lg bg-[#14181F] border border-white/[0.08] pl-9 pr-3 py-2 text-xs text-neutral-100 placeholder:text-neutral-500 focus:outline-none focus:border-[#E5A032]"
          />
        </div>
      </div>

      <div className="grid grid-cols-1 lg:grid-cols-12 gap-6 items-start">
        {/* File Tree */}
        <aside className="lg:col-span-4 bg-[#12161C] border border-white/[0.08] rounded-xl p-4 space-y-4 max-h-[680px] overflow-y-auto">
          {grouped.length === 0 ? (
            <p className="text-xs text-neutral-400 py-6 text-center">
              Aucun fichier ne correspond à « {query} ».
            </p>
          ) : (
            grouped.map(([group, files]) => (
              <div key={group} className="space-y-1">
                <h2 className="text-xs font-semibold text-neutral-400 px-2 pb-1">
                  {group}
                </h2>
                {files.map((f) => {
                  const active = activeFile.path === f.path;
                  const shortName = f.path.split('/').pop();
                  return (
                    <button
                      key={f.path}
                      onClick={() => setSelectedPath(f.path)}
                      className={`w-full text-left px-2.5 py-2 rounded-md transition-colors ${
                        active
                          ? 'bg-[#E5A032]/15 text-[#E5A032]'
                          : 'text-neutral-300 hover:bg-white/[0.04] hover:text-neutral-100'
                      }`}
                    >
                      <div className="text-xs font-mono truncate">{shortName}</div>
                      <div className="text-[11px] text-neutral-500 truncate mt-0.5">{f.summary}</div>
                    </button>
                  );
                })}
              </div>
            ))
          )}
        </aside>

        {/* Viewer */}
        <div className="lg:col-span-8 bg-[#12161C] border border-white/[0.08] rounded-xl overflow-hidden flex flex-col">
          <div className="flex flex-wrap items-center justify-between gap-3 px-4 py-3 border-b border-white/[0.08] bg-[#161B23]">
            <div className="min-w-0">
              <p className="text-xs font-mono text-neutral-100 truncate">{activeFile.path}</p>
              <p className="text-[11px] text-neutral-400 mt-0.5 font-mono tabular-nums">
                {lineCount} lignes · {activeFile.group}
              </p>
            </div>
            <div className="flex items-center gap-2 shrink-0">
              <button
                onClick={handleCopy}
                className="inline-flex items-center gap-1.5 px-3 py-1.5 text-xs font-medium rounded-md border border-white/[0.1] bg-[#0B0D10] text-neutral-200 hover:border-white/25 transition-colors whitespace-nowrap shrink-0"
              >
                {copied ? <Check className="w-3.5 h-3.5 text-emerald-400" /> : <Copy className="w-3.5 h-3.5" />}
                <span>{copied ? 'Copié' : 'Copier'}</span>
              </button>
              <button
                onClick={handleDownload}
                className="inline-flex items-center gap-1.5 px-3 py-1.5 text-xs font-medium rounded-md bg-[#E5A032] text-[#0B0D10] hover:bg-[#efae42] transition-colors whitespace-nowrap shrink-0"
              >
                <Download className="w-3.5 h-3.5" />
                <span>Télécharger</span>
              </button>
            </div>
          </div>

          <pre className="p-4 text-[12px] leading-relaxed font-mono text-neutral-200 overflow-auto max-h-[600px] bg-[#0B0D10]">
            <code>{activeFile.content}</code>
          </pre>
        </div>
      </div>
    </section>
  );
}
