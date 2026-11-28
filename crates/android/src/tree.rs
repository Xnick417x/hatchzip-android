//! An archive's contents as folders, so the app can browse an archive the way
//! it browses a disk. Built once when the archive opens; an archive can hold
//! a million entries, so a folder is listed on demand rather than sent whole.

use std::collections::HashMap;

use hatchzip_core::archive::Kind;
use hatchzip_core::engine::Job;
use serde::Serialize;

#[derive(Default)]
struct Node {
    name: String,
    size: u64,
    dir: bool,
    link: bool,
    /// Files below a folder, links included.
    files: u64,
    mtime: Option<i64>,
    children: Vec<usize>,
}

#[derive(Debug, Serialize, PartialEq, Eq)]
#[serde(rename_all = "camelCase")]
pub struct Entry {
    pub name: String,
    /// From the archive's top, with `/` between names.
    pub path: String,
    pub dir: bool,
    pub link: bool,
    pub size: u64,
    pub files: u64,
    /// Seconds since 1970, when the archive records it.
    pub mtime: Option<i64>,
}

pub struct Tree {
    nodes: Vec<Node>,
    /// Folder path to node, for listing by path.
    folders: HashMap<String, usize>,
}

fn epoch(t: std::time::SystemTime) -> Option<i64> {
    match t.duration_since(std::time::UNIX_EPOCH) {
        Ok(d) => i64::try_from(d.as_secs()).ok(),
        Err(e) => i64::try_from(e.duration().as_secs()).ok().map(|s| -s),
    }
}

impl Tree {
    pub fn new(job: Option<&Job>) -> Self {
        let mut tree = Self {
            nodes: vec![Node {
                dir: true,
                ..Default::default()
            }],
            folders: HashMap::from([(String::new(), 0)]),
        };
        let Some(job) = job else { return tree };
        // Units run from the end of the archive; reversed they are in the
        // archive's own order, which is how people expect to see it.
        for item in job.units.iter().rev().flat_map(|u| &u.items) {
            let text = item.path.to_string_lossy();
            let parts: Vec<&str> = text
                .split(['/', '\\'])
                .filter(|p| !p.is_empty() && *p != ".")
                .collect();
            if parts.is_empty() {
                continue;
            }
            let is_dir = item.kind == Kind::Dir;
            let mut parent = 0;
            let mut path = String::new();
            let mut ancestors = vec![0];
            for (i, part) in parts.iter().enumerate() {
                let last = i + 1 == parts.len();
                if !path.is_empty() {
                    path.push('/');
                }
                path.push_str(part);
                let dir = !last || is_dir;
                if dir {
                    let child = match tree.folders.get(&path) {
                        Some(&c) => c,
                        None => {
                            let c = tree.push(parent, part, true);
                            tree.folders.insert(path.clone(), c);
                            c
                        }
                    };
                    if last {
                        tree.nodes[child].mtime = item.mtime.and_then(epoch);
                    }
                    parent = child;
                    ancestors.push(child);
                } else {
                    let c = tree.push(parent, part, false);
                    let node = &mut tree.nodes[c];
                    node.size = item.size;
                    node.link = item.kind != Kind::File;
                    node.mtime = item.mtime.and_then(epoch);
                    for &a in &ancestors {
                        let a = &mut tree.nodes[a];
                        a.size = a.size.saturating_add(item.size);
                        a.files += 1;
                    }
                }
            }
        }
        for i in 0..tree.nodes.len() {
            let mut children = std::mem::take(&mut tree.nodes[i].children);
            children.sort_by_cached_key(|&c| {
                let n = &tree.nodes[c];
                (!n.dir, n.name.to_lowercase(), n.name.clone())
            });
            tree.nodes[i].children = children;
        }
        tree
    }

    fn push(&mut self, parent: usize, name: &str, dir: bool) -> usize {
        let c = self.nodes.len();
        self.nodes.push(Node {
            name: name.to_string(),
            dir,
            ..Default::default()
        });
        self.nodes[parent].children.push(c);
        c
    }

    fn entry(&self, node: usize, path: String) -> Entry {
        let n = &self.nodes[node];
        Entry {
            name: n.name.clone(),
            path,
            dir: n.dir,
            link: n.link,
            size: n.size,
            files: if n.dir { n.files } else { 1 },
            mtime: n.mtime,
        }
    }

    /// The folder's direct children, folders first. `None` when there is no
    /// such folder. `""` is the top.
    pub fn list(&self, dir: &str) -> Option<Vec<Entry>> {
        let dir = dir.trim_matches('/');
        let &node = self.folders.get(dir)?;
        Some(
            self.nodes[node]
                .children
                .iter()
                .map(|&c| {
                    let name = &self.nodes[c].name;
                    let path = if dir.is_empty() {
                        name.clone()
                    } else {
                        format!("{dir}/{name}")
                    };
                    self.entry(c, path)
                })
                .collect(),
        )
    }

    /// Entries whose name contains `query`, ignoring case, at most `limit`.
    pub fn search(&self, query: &str, limit: usize) -> Vec<Entry> {
        let query = query.to_lowercase();
        let mut found = Vec::new();
        if query.is_empty() {
            return found;
        }
        let mut stack = vec![(0usize, String::new())];
        while let Some((node, path)) = stack.pop() {
            for &c in self.nodes[node].children.iter().rev() {
                let n = &self.nodes[c];
                let child = if path.is_empty() {
                    n.name.clone()
                } else {
                    format!("{path}/{}", n.name)
                };
                if n.name.to_lowercase().contains(&query) {
                    found.push(self.entry(c, child.clone()));
                    if found.len() >= limit {
                        return found;
                    }
                }
                if n.dir {
                    stack.push((c, child));
                }
            }
        }
        found
    }

    pub fn files(&self) -> u64 {
        self.nodes[0].files
    }

    pub fn top_level(&self) -> usize {
        self.nodes[0].children.len()
    }
}
