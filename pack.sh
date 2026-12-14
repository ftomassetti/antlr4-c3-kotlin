VERSION=`./gradlew -q version | grep Version | cut -f 2 -d " "`
PASSPHRASE=`cat ~/.gnupg/passphrase.txt`
GPGPARAMS="--passphrase $PASSPHRASE --batch --yes --no-tty"
./gradlew assemble generatePomFileForMavenJavaPublication

sed s/unspecified/$VERSION/g build/publications/mavenJava/pom-default.xml > build/pom_corrected.xml
mv build/pom_corrected.xml build/pom.xml
gpg $GPGPARAMS -ab build/pom.xml
gpg $GPGPARAMS -ab build/libs/antlr4-c3-kotlin-${VERSION}.jar
gpg $GPGPARAMS -ab build/libs/antlr4-c3-kotlin-${VERSION}-sources.jar
cd build/libs
jar -cvf bundle-antlr4-c3-kotlin.jar ../pom.xml ../pom.xml.asc antlr4-c3-kotlin-${VERSION}.jar antlr4-c3-kotlin-${VERSION}.jar.asc antlr4-c3-kotlin-${VERSION}-sources.jar antlr4-c3-kotlin-${VERSION}-sources.jar.asc
cd ../../..
