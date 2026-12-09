# Wiki patches

Patches for the GitHub wiki (`https://github.com/anti43/openyabs.wiki.git`) that could not be pushed from the development session.

Apply and push:

```bash
git clone https://github.com/anti43/openyabs.wiki.git
cd openyabs.wiki
git am ../openyabs/docs/wiki-patches/wiki-kurzfristige-beschaeftigung.patch
git push
```

| Patch | Content |
| :--- | :--- |
| `wiki-kurzfristige-beschaeftigung.patch` | Pages *Kurzfristige-Beschaeftigung-Plugin* / *Short-term-employment-plugin-(EN)*, links in the entry pages, `_Sidebar` and the plugin overviews |

Delete the patch from this folder once it is applied.
