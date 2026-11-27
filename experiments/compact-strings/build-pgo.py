"""Build the Darwin PGO variant from an existing full-LTO sjsonnet native directory."""

import argparse
from concurrent.futures import ThreadPoolExecutor
import json
import os
from pathlib import Path
import shlex
import shutil
import subprocess


def deployment_fixture(root):
    libraries = root / 'lib'
    libraries.mkdir(exist_ok=True)
    (root / 'services.json').write_text(json.dumps([
        {'name': f'service-{i}', 'replicas': 1 + i % 3, 'port': 8000 + i % 90,
         'zone': ['alpha', 'beta', 'gamma'][i % 3], 'priority': i % 7}
        for i in range(144)
    ]))
    sources = []
    for index, image in enumerate(
        ('gateway', 'cache', 'postgres', 'collector', 'api', 'router', 'worker', 'dashboard')
    ):
        library = libraries / f'{image}.libsonnet'
        library.write_text('''
{
  deployment(name, zone, replicas, port, priority): {
    apiVersion: 'apps/v1',
    kind: 'Deployment',
    metadata: {
      name: name,
      labels: { name: name, zone: zone } + { priority: std.toString(priority) },
    },
    spec: {
      replicas: replicas,
      selector: { matchLabels: { name: name } },
      template: {
        metadata: { labels: { name: name, zone: zone } },
        spec: {
          containers: [
            { name: name, image: self.name + ':3', ports: [{ containerPort: port }] },
          ],
        },
      },
    },
  },
  service(name, zone, port): {
    apiVersion: 'v1',
    kind: 'Service',
    metadata: { name: name, labels: { zone: zone } },
    spec: { selector: { name: name }, ports: [{ protocol: 'TCP', port: port }] },
  },
  family: ''' + json.dumps(image) + ''',
  index: ''' + str(index) + ''',
}
''')
        sources.append(f'import "{library.name}"')
    entry = root / 'deployments.jsonnet'
    entry.write_text('local plugins = [' + ', '.join(sources) + '];\n' + '''
local services = import 'services.json';
local make(p, s) =
  local name = p.family + '-' + s.name;
  local defaults = { enabled: true, replicas: 1, namespace: 'default' };
  local overrides = defaults + { replicas: s.replicas, namespace: s.zone };
  {
    [name + '-deployment']: p.deployment(name, s.zone, overrides.replicas, s.port, s.priority)
      + { metadata+: { namespace: overrides.namespace } },
    [name + '-service']: p.service(name, s.zone, s.port)
      + { metadata+: { namespace: overrides.namespace } },
  };
std.foldl(function(a, b) a + b, [
  make(p, s) for s in services for p in plugins
  if s.priority == p.index % 7
], {})
''')
    return ['-J', libraries, entry]


def pipeline_fixture(root):
    entry = root / 'pipeline.jsonnet'
    entry.write_text('''
local config = import 'services.json';
local stages = ['compile', 'test', 'verify', 'publish'];
local buildStage(stage, entries) = {
  [entry.name + '-' + stage]: {
    stage: stage,
    variables: { PORT: std.toString(entry.port), ZONE: entry.zone },
    script: ['echo ' + stage, 'run ' + entry.name + ' --replicas=' + entry.replicas],
    artifacts: if stage == 'test' then { paths: ['reports/' + entry.name] } else {},
  }
  for entry in entries
};
std.foldl(function(a, b) a + b, [
  buildStage(stage, std.filter(function(entry) entry.priority > 1, config))
  for stage in stages
], {})
''')
    return [entry]


def small_fixtures(work):
    programs = {
        "service": '{ service: { name: "catalog", ports: [8000, 8001], enabled: true }, message: "café" }',
        "functional": 'local r = std.range(1,160); {evens: [x for x in r if x % 2 == 0], total: std.foldl(function(a,b) a+b,r,0)}',
        "objects": 'local base = {host: "endpoint", v: 2}; [base + {port: 8000+i, id: std.toString(i)} for i in std.range(0,40)]',
        "importing": 'local a = import "train-data.json"; {count: std.length(a), entries: [item + {ok: true} for item in a]}',
    }
    records = [{"name": f"pod-{i}", "labels": {"tier": "web", "region": "west"}, "values": [1, 2, 3]}
               for i in range(60)]
    (work / "train-data.json").write_text(json.dumps(records))
    fixtures = []
    for name, source in programs.items():
        path = work / (name + ".jsonnet")
        path.write_text(source + "\n")
        fixtures.append((name, [path]))
    return fixtures


def literal_fixtures(work):
    numbers = work / "numeric-data.jsonnet"
    values = [str((i * 7877) % 2_000_003 if i % 5 else i % 128) for i in range(12000)]
    numbers.write_text("local values = [" + ",".join(values) + "];\n" + """
{
  count: std.length(values),
  boundary: values[4096],
  sample: std.filter(function(value) value % 5 == 0, values[100:300]),
  head: std.reverse(values[:40]),
}
""")
    report = work / "generated-report.jsonnet"
    rows = "".join(
        f"  series {i % 40}, stage %(stage)s, worker %(worker)s, duration={i % 500}ms for node {i}\n"
        for i in range(2500)
    )
    report.write_text("{ report: |||\n" + rows + "||| % {stage: 'test', worker: 'node-12'} }\n")
    return [("numeric-data", [numbers]), ("generated-report", [report])]


def train(executable, work, fixtures):
    profiles = []
    env = {key: value for key, value in os.environ.items() if not key.startswith("GC_")}
    for name, args in fixtures:
        for i in range(3):
            profile = work / f"{name}-{i}.profraw"
            profile.unlink(missing_ok=True)
            subprocess.run([executable, *args], env=env | {"LLVM_PROFILE_FILE": str(profile)},
                           stdout=subprocess.DEVNULL, check=True, timeout=60)
            profiles.append(profile)
    return profiles


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--native", type=Path, required=True, help="directory containing llvmLinkInfo")
    parser.add_argument("--work", type=Path, required=True, help="scratch directory for objects and profiles")
    parser.add_argument("--libcrypto", type=Path, required=True, help="path to Darwin libcrypto.a")
    parser.add_argument("--output", type=Path, required=True, help="destination for the stripped executable")
    parser.add_argument("--deployment-workloads", action="store_true",
                        help="also train with synthetic service deployments and build pipelines")
    parser.add_argument("--literal-workloads", action="store_true",
                        help="also train with generated integer arrays and a text report")
    args = parser.parse_args()
    native = args.native.resolve(strict=True)
    work = args.work.resolve()
    work.mkdir(parents=True, exist_ok=True)
    link_args = shlex.split((native / "llvmLinkInfo").read_text())
    link_args.remove("-rdynamic")
    link_args[link_args.index("-lcrypto")] = str(args.libcrypto.resolve(strict=True))
    link_args.extend(["-Wl,-dead_strip", "-Wl,-exported_symbol,_main"])
    modules = [arg for arg in link_args if "/generated/" in arg and arg.endswith(".ll.o")]
    if not modules:
        parser.error("llvmLinkInfo contains no generated LLVM modules")

    def link(stage, compile_flags, link_flags):
        directory = work / stage
        directory.mkdir(exist_ok=True)

        def compile_module(original):
            obj = Path(original)
            target = directory / obj.name
            subprocess.run([
                "/usr/bin/clang", "-c", "-O3", "-fvisibility=hidden", "-fomit-frame-pointer",
                "-Wno-override-module", "-flto=full", *compile_flags, obj.with_suffix(""), "-o", target,
            ], cwd=native, check=True)
            return original, str(target)

        with ThreadPoolExecutor(max_workers=5) as pool:
            replacements = dict(pool.map(compile_module, modules))
        flags = [replacements.get(arg, arg) for arg in link_args]
        executable = directory / "sjsonnet"
        flags[flags.index("-o") + 1] = str(executable)
        subprocess.run(["/usr/bin/clang++", *flags, *link_flags], cwd=native, check=True)
        return executable

    instrument_flags = ["-fprofile-generate", "-ftemporal-profile"]
    instrumented = link("instrumented", instrument_flags, instrument_flags)
    profiles = train(instrumented, work, small_fixtures(work))
    merged = work / "merged.profdata"
    subprocess.run(["xcrun", "llvm-profdata", "merge", "-o", merged, *profiles], check=True)
    order = work / "order.txt"
    subprocess.run(["xcrun", "llvm-profdata", "order", "--output", order, merged], check=True)
    darwin_order = work / "order.darwin"
    # Mach-O prefixes external symbols with an underscore.
    darwin_order.write_text("".join("_" + name + "\n" for name in order.read_text().splitlines() if name))
    if args.deployment_workloads:
        extended = work / "deployments"
        extended.mkdir(exist_ok=True)
        profiles.extend(train(instrumented, extended, [
            ("deployments", deployment_fixture(extended)),
            ("pipeline", pipeline_fixture(extended)),
        ]))
        merged = work / "mixed.profdata"
        subprocess.run(["xcrun", "llvm-profdata", "merge", "-o", merged, *profiles], check=True)
    if args.literal_workloads:
        literals = work / "literals"
        literals.mkdir(exist_ok=True)
        literal_profiles = train(instrumented, literals, literal_fixtures(literals))
        expanded = work / "literal.profdata"
        subprocess.run(["xcrun", "llvm-profdata", "merge", "-o", expanded, merged,
                        *literal_profiles], check=True)
        merged = expanded
    profile = "-fprofile-use=" + str(merged)
    executable = link("optimized", [profile], [profile, "-Wl,-order_file," + str(darwin_order)])
    shutil.copy2(executable, args.output)
    subprocess.run(["/usr/bin/strip", args.output], check=True)


if __name__ == "__main__":
    main()
