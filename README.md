[![Build Status](https://travis-ci.org/mmbase/mmbase.svg?)](https://travis-ci.org/mmbase/mmbase)


# MMBase on Github!
This is the code originally maintained by the subversion repository on http://scm.mmbase.org/view/

MMBase is the CMS we worked on in the 00's (it was open sourced in 2000). It kind of died more or less  around 2012. The site subversion and maven repositories are still up, but I suppose that will not be for ever.

I decided to migrate the code to github now, and may be split it up a bit. I may even start to reuse some code. I e.g. would sometimes still like to use the taglib. 

So I just started to split out the monolithic repository 'mmbase' the parts I suppose might still be usefull, and make them available via maven central.

# MMBase
MMBase is an object relational mapping tool to build advanced flexible Java based web applications with strong multi media features. MMBase was originally developed by the Dutch broadcast company VPRO but has been open source since March 2000.





# Building

Parts of MMBase are in their own repositories in https://github.com/mmbase, with their own versions (set as properties in the root `pom.xml` here). Their snapshots are not necessarily on Maven Central, so build them locally first, in this order:

1. [mmbase-bom](https://github.com/mmbase/mmbase-bom), [mmbase-parent](https://github.com/mmbase/mmbase-parent), [mmbase-utils](https://github.com/mmbase/mmbase-utils), [mmbase-bridge](https://github.com/mmbase/mmbase-bridge), [mmbase-maven-plugin](https://github.com/mmbase/mmbase-maven-plugin)
2. core and resources of this repository: `./mvnw install -pl core,applications/resources -am`
3. [mmbase-rmmci](https://github.com/mmbase/mmbase-rmmci) and [mmbase-taglib](https://github.com/mmbase/mmbase-taglib), which need those
4. the rest of this repository: `./mvnw install`

E.g. with all repositories checked out next to each other:

```sh
for r in mmbase-bom mmbase-parent mmbase-utils mmbase-bridge mmbase-maven-plugin; do (cd ../$r && ../mmbase/mvnw install) ; done
./mvnw install -pl core,applications/resources -am
for r in mmbase-rmmci mmbase-taglib; do (cd ../$r && ../mmbase/mvnw install) ; done
./mvnw install
```

# Publishing

`./build-all.sh` deploys snapshots directly, and for a release it makes, checks and (after confirmation) uploads one bundle to Maven Central, which allows only a few publications a month.

With `PUBLISH_TO=github ./build-all.sh` (profile `publish-github`, `-Dpublish.to=github`) it deploys to GitHub Packages instead: `https://maven.pkg.github.com/mmbase/mmbase`, server id `github`. In GitHub Actions: run the build workflow by hand with `publishTo: github`. Using artifacts from GitHub Packages needs that repository and a token with `read:packages` in `settings.xml` (also for public packages).
