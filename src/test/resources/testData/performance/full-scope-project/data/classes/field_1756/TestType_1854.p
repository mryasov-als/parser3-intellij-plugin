@CLASS
TestType_1854

@OPTIONS
locals


@auto[]
$self.field_1920[https://test.com]
^if(($env:REMOTE_ADDR eq 'test_address' && $form:field_1921 ne 'false') || $MAIN:TestType_1922){$self.field_1920[https://test.com]}
$self.field_1923[field_1924]



@create[]
$self.field_1925[
	$.field_680[/../data/cache/field_1926]
	$.field_607(5 * 60)
]

@field_1927[options]
^self.field_1925.add[$options]

@field_1856[]
$self.field_1920[https://test.com]


@field_33[uri;field_1807][locals]
^if(^uri.pos[?] != 0){$uri[?$uri]}
$uri[${uri}&field_661=$self.field_1923]
$field_24[$self.field_1920/$uri]
$field_28[
	$.field_24[$field_24]
	$.field_39(60)
	$.field_38(0)
	^if($env:REMOTE_ADDR eq 'test_address'){
		$.field_49[field_56]
		$.field_51[field_57#field_58]
	}
	^if($field_1807){
		$.field_48[$field_1807]
	}
]
$f[^curl:load[$field_28]]
^try{
	$result[^json:parse[^taint[as-is][$f.text]]]
}{
	$field_1928[
		$.field_28[$field_28]
		$.f[
			$.status[$f.status]
			$.text[$f.text]
		]
		$.field_46[$field_46]
	]
# Тестовый комментарий
	^field_44[
		$.TestType_1930[
			^if($env:REMOTE_ADDR ne 'test_address'){
				$field_24[^field_24.replace[$self.field_1923;***]]
			}
			$.field_24[$field_24]
			$.text[$f.text]
		]
	]
}

@field_1929[data]
$s[^json:string[$data;$.field_354(1)]]
$field_680[/../field_1931/field_1932]
$now[^date::now[]]
$field_1933[^now.sql-string[]]
$field_1933[^field_1933.match[\TestType_591+][g]{field_600}]
$field_682[$field_680/${field_1933}.json]
$i(0)
^while(-f $field_682){
	^i.inc[]
	$field_682[$field_680/${field_1933}field_600${i}.json]
}
^s.save[$field_682]

@field_1934[field_1874]
$result[^self.field_33[field_786=field_1935&field_1874=^taint[uri][$field_1874]]]
$result($result.id)

@field_1936[id]
$result[^self.field_33[field_786=field_1937&id=$id]]

@field_1938[id]
$result[^self.field_33[field_786=field_1939&id=$id]]

@field_1940[id]
$result[^self.field_33[field_786=field_1941&id=$id]]

@field_1942[field_1943;field_1944]
$result[^self.field_33[field_786=field_1945&field_1943=$field_1943^if(def $field_1944){&field_1944=1}]]

@field_1946[field_1943]
$result[^self.field_33[field_786=field_1947&field_1943=$field_1943]]

@field_1948[field_1943;field_1949]
$field_28[^table::create{name	value}]
^field_28.append{field_786	field_1945}
^field_28.append{field_1943	$field_1943}
^if($field_1949.field_1950){^field_28.append{field_1951	1}}
^if($field_1949.field_1952){^field_28.append{field_1953	1}}
$result[^self.field_33[^field_28.menu{$field_28.name=$field_28.value}[&]]]

@field_1954[field_1943]
$result[^self.field_33[field_786=field_1955&field_1943=$field_1943]]

@field_1956[uri;field_1807]
$field_1957[^math:md5[${uri}field_600^json:string[$field_1807]]]
$src[$self.field_1925.field_680/$field_1957]
$field_1958[^cache[$src]($self.field_1925.field_607){
	$json[^self.field_33[$uri;$field_1807]]
	^json:string[$json]
}]
$field_1958[^field_1958.trim[]]
$result[^json:parse[^taint[as-is][$field_1958]]]

@field_1959[id]
$result[^self.field_33[field_786=field_1960&id=$id]]
