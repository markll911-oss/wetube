cd shots && git init -q && git checkout -q -b ci-screens && git add . && git -c user.name=ci -c user.email=ci@users.noreply.github.com commit -qm shots
git push -f "https://x-access-token:${GH_T}@github.com/${GITHUB_REPOSITORY}" ci-screens
