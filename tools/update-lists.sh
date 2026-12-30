#!/bin/zsh
# Downloads the filter lists shipped in the APK and checks that they work.
# The TV prepares them itself, because prepared data only fits the same kind of processor.
set -e
cd "${0:A:h}/.."
export PATH="$HOME/.cargo/bin:$PATH"
dir=native/target/lists
mkdir -p $dir
curl -fsSL -m 60 -o $dir/easylist.txt https://easylist.to/easylist/easylist.txt &
curl -fsSL -m 60 -o $dir/easyprivacy.txt https://easylist.to/easylist/easyprivacy.txt &
curl -fsSL -m 60 -o $dir/liste_fr.txt https://easylist-downloads.adblockplus.org/liste_fr.txt &
wait
for f in easylist easyprivacy liste_fr; do
  head -1 $dir/$f.txt | grep -q '^\[Adblock' || { echo "$f is not a filter list"; exit 1; }
done
cargo run --quiet --manifest-path native/Cargo.toml --release --bin compile_lists -- \
  $dir/engine.dat $dir/easylist.txt $dir/easyprivacy.txt $dir/liste_fr.txt
mkdir -p app/src/main/assets/lists
cp $dir/easylist.txt $dir/easyprivacy.txt $dir/liste_fr.txt app/src/main/assets/lists/
