import { useEffect, useMemo, useState } from 'react';
import { Code2, FileCode2, FlaskConical, FolderCog, Search, Copy, Check } from 'lucide-react';

interface FileEntry {
  path: string;
  name: string;
  category: 'config' | 'source' | 'test';
  bytes: number;
  lines: number;
}

interface WorkspaceData {
  ok: boolean;
  repo: {
    name?: string;
    description?: string;
    manifestVersion?: number;
    pluginLists?: string[];
  };
  plugin: {
    version: number | null;
    statusCode: number | null;
    statusLabel: string;
    language: string;
    authors: string[];
    tvTypes: string[];
    description: string;
  };
  files: FileEntry[];
}

export default function App() {
  const [workspace, setWorkspace] = useState<WorkspaceData | null>(null);
  const [selectedPath, setSelectedPath] = useState<string>('MultiStremio/src/main/kotlin/com/multistremio/MultiStremio.kt');
  const [fileContent, setFileContent] = useState<string>('');
  const [loadingFile, setLoadingFile] = useState<boolean>(false);
  const [filter, setFilter] = useState<string>('');
  const [copied, setCopied] = useState<boolean>(false);
  const [error, setError] = useState<string | null>(null);

  useEffect(() => {
    fetch('/api/workspace')
      .then((r) => r.json())
      .then((data: WorkspaceData) => {
        if (!data.ok) {
          setError('Could not load CloudStream extension workspace.');
          return;
        }
        setWorkspace(data);
        const preferred =
          data.files.find((f) => f.path.endsWith('/MultiStremio.kt'))?.path ||
          data.files[0]?.path ||
          '';
        if (preferred) setSelectedPath(preferred);
      })
      .catch(() => setError('Could not reach workspace server.'));
  }, []);

  useEffect(() => {
    if (!selectedPath) return;
    setLoadingFile(true);
    fetch(`/api/file?path=${encodeURIComponent(selectedPath)}`)
      .then((r) => r.json())
      .then((data: { ok: boolean; content?: string }) => {
        if (data.ok && typeof data.content === 'string') {
          setFileContent(data.content);
        } else {
          setFileContent('// Unable to read file');
        }
      })
      .catch(() => setFileContent('// Error fetching file'))
      .finally(() => setLoadingFile(false));
  }, [selectedPath]);

  const filteredFiles = useMemo(() => {
    if (!workspace) return [];
    const q = filter.trim().toLowerCase();
    if (!q) return workspace.files;
    return workspace.files.filter(
      (f) => f.name.toLowerCase().includes(q) || f.path.toLowerCase().includes(q),
    );
  }, [workspace, filter]);

  const grouped = useMemo(() => {
    return {
      config: filteredFiles.filter((f) => f.category === 'config'),
      source: filteredFiles.filter((f) => f.category === 'source'),
      test: filteredFiles.filter((f) => f.category === 'test'),
    };
  }, [filteredFiles]);

  const codeLines = useMemo(() => fileContent.split('\n'), [fileContent]);

  const handleCopyPath = async () => {
    try {
      await navigator.clipboard.writeText(selectedPath);
      setCopied(true);
      setTimeout(() => setCopied(false), 1500);
    } catch {
      // Clipboard unavailable in restricted iframe
    }
  };

  if (error) {
    return (
      <div className="min-h-screen flex items-center justify-center bg-slate-950 text-slate-200 p-6">
        <div className="max-w-md rounded-xl border border-rose-500/30 bg-rose-950/20 p-5 text-sm">
          {error}
        </div>
      </div>
    );
  }

  return (
    <div className="h-screen flex flex-col bg-slate-950 text-slate-100">
      <header className="shrink-0 border-b border-slate-800/90 bg-slate-900/70 px-5 py-3 flex flex-wrap items-center justify-between gap-4">
        <div className="flex items-center gap-3">
          <div className="h-9 w-9 rounded-lg bg-indigo-500/15 border border-indigo-400/30 flex items-center justify-center text-indigo-300">
            <Code2 className="h-5 w-5" />
          </div>
          <div>
            <div className="flex items-center gap-2.5">
              <h1 className="text-base font-semibold tracking-tight text-white">
                {workspace?.repo.name || 'MultiStremio'} CloudStream Extension
              </h1>
              {workspace?.plugin.version !== null && workspace?.plugin.version !== undefined && (
                <span className="rounded bg-indigo-500/15 border border-indigo-400/25 px-2 py-0.5 text-xs font-mono text-indigo-300">
                  v{workspace.plugin.version}
                </span>
              )}
              {workspace?.plugin.statusLabel && (
                <span className="rounded bg-slate-800 border border-slate-700 px-2 py-0.5 text-xs text-slate-300">
                  {workspace.plugin.statusLabel}
                </span>
              )}
            </div>
            <p className="text-xs text-slate-400 mt-0.5 max-w-3xl truncate">
              {workspace?.plugin.description || workspace?.repo.description || 'CloudStream Kotlin plugin workspace'}
            </p>
          </div>
        </div>

        <div className="flex flex-wrap items-center gap-2 text-xs text-slate-400">
          {workspace?.plugin.tvTypes.map((t) => (
            <span
              key={t}
              className="rounded border border-slate-800 bg-slate-900 px-2 py-0.5 text-slate-300"
            >
              {t}
            </span>
          ))}
        </div>
      </header>

      <div className="flex-1 min-h-0 flex">
        <aside className="w-80 shrink-0 border-r border-slate-800/90 bg-slate-900/35 flex flex-col">
          <div className="p-3 border-b border-slate-800/80">
            <div className="relative">
              <Search className="h-4 w-4 text-slate-500 absolute left-3 top-1/2 -translate-y-1/2" />
              <input
                type="text"
                value={filter}
                onChange={(e) => setFilter(e.target.value)}
                placeholder="Filter Kotlin / Gradle files..."
                className="w-full rounded-lg border border-slate-800 bg-slate-950/90 pl-9 pr-3 py-1.5 text-xs text-slate-100 placeholder:text-slate-500 focus:outline-none focus:border-indigo-500/60"
              />
            </div>
          </div>

          <div className="flex-1 overflow-y-auto p-2 space-y-4">
            <FileGroup
              title="Gradle & Repo Config"
              icon={<FolderCog className="h-3.5 w-3.5 text-amber-400" />}
              files={grouped.config}
              selectedPath={selectedPath}
              onSelect={setSelectedPath}
            />
            <FileGroup
              title={`Plugin Kotlin Sources (${grouped.source.length})`}
              icon={<FileCode2 className="h-3.5 w-3.5 text-indigo-400" />}
              files={grouped.source}
              selectedPath={selectedPath}
              onSelect={setSelectedPath}
            />
            <FileGroup
              title={`Unit & Screenshot Tests (${grouped.test.length})`}
              icon={<FlaskConical className="h-3.5 w-3.5 text-emerald-400" />}
              files={grouped.test}
              selectedPath={selectedPath}
              onSelect={setSelectedPath}
            />
          </div>
        </aside>

        <main className="flex-1 min-w-0 flex flex-col bg-slate-950">
          <div className="shrink-0 border-b border-slate-800/80 bg-slate-900/30 px-4 py-2 flex items-center justify-between gap-3">
            <div className="font-mono text-xs text-slate-300 truncate">{selectedPath}</div>
            <div className="flex items-center gap-3 shrink-0">
              <span className="text-xs text-slate-500">{codeLines.length} lines</span>
              <button
                type="button"
                onClick={handleCopyPath}
                className="inline-flex items-center gap-1.5 rounded border border-slate-800 bg-slate-900 hover:bg-slate-800 px-2.5 py-1 text-xs text-slate-300 transition-colors cursor-pointer"
              >
                {copied ? <Check className="h-3.5 w-3.5 text-emerald-400" /> : <Copy className="h-3.5 w-3.5" />}
                {copied ? 'Copied' : 'Copy path'}
              </button>
            </div>
          </div>

          <div className="shrink-0 border-b border-slate-800/60 bg-indigo-950/20 px-4 py-2 text-xs text-slate-300">
            All CloudStream Kotlin &amp; Gradle files are intact and ready to edit. Build target:{' '}
            <code className="font-mono text-indigo-300">gradle testDebugUnitTest make makePluginsJson</code> (via{' '}
            <code className="font-mono text-slate-400">.github/workflows/build.yml</code>).
          </div>

          <div className="flex-1 overflow-auto font-mono text-xs leading-5">
            {loadingFile ? (
              <div className="p-6 text-slate-500">Loading {selectedPath}...</div>
            ) : (
              <table className="w-full border-collapse">
                <tbody>
                  {codeLines.map((line, idx) => (
                    <tr key={idx} className="hover:bg-slate-900/50">
                      <td className="select-none w-12 px-3 py-0.5 text-right text-slate-600 border-r border-slate-900 align-top">
                        {idx + 1}
                      </td>
                      <td className="px-4 py-0.5 text-slate-200 whitespace-pre">{line}</td>
                    </tr>
                  ))}
                </tbody>
              </table>
            )}
          </div>
        </main>
      </div>
    </div>
  );
}

function FileGroup({
  title,
  icon,
  files,
  selectedPath,
  onSelect,
}: {
  title: string;
  icon: React.ReactNode;
  files: FileEntry[];
  selectedPath: string;
  onSelect: (path: string) => void;
}) {
  if (files.length === 0) return null;
  return (
    <div>
      <div className="px-2 py-1 flex items-center gap-1.5 text-[11px] font-medium uppercase tracking-wider text-slate-400">
        {icon}
        <span>{title}</span>
      </div>
      <div className="mt-0.5 space-y-0.5">
        {files.map((f) => {
          const active = f.path === selectedPath;
          return (
            <button
              key={f.path}
              type="button"
              onClick={() => onSelect(f.path)}
              className={`w-full text-left px-2.5 py-1.5 rounded-md text-xs flex items-center justify-between gap-2 transition-colors cursor-pointer ${
                active
                  ? 'bg-indigo-500/15 text-indigo-200 border border-indigo-500/30'
                  : 'text-slate-300 hover:bg-slate-800/60 border border-transparent'
              }`}
            >
              <span className="truncate font-mono">{f.name}</span>
              <span className="text-[10px] text-slate-500 shrink-0">{f.lines}L</span>
            </button>
          );
        })}
      </div>
    </div>
  );
}
