@CLASS
TestApi

@OPTIONS
locals

@field_47[field_24;field_48;field_29][locals]
$f[^curl:load[
	$.field_24[$field_24]
	$.field_39(10)
	$.field_38(0)
	$.field_49[field_50]
	$.field_51[TestType_52]
	^if($field_48){$.field_48[$field_48]}
	^if(def $field_29){$.field_29[$field_29]}
]]
$result[^json:parse[^taint[as-is][$f.text]]]


@field_53[field_24;field_48;field_29][locals]
$f[^curl:load[
	$self.field_54.field_53
	$.field_24[$field_24]
	^if($MAIN:TestType_55){
		$.field_39($MAIN:TestType_55)
	}{
		$.field_39(60)
	}
	$.field_38(0)
	$.field_49[field_56]
	$.field_51[field_57#field_58]
	^if($field_48){
		$.field_34[1]
		$.field_48[$field_48]
	}
	^if(def $field_29){$.field_34[1] $.field_29[$field_29]}
]]
$MAIN:TestType_59[
	$.text[$f.text]
	$.status[$f.status]
	$.TestType_60[$f.TestType_60]
]
^try{
	$result[^json:parse[^taint[as-is][$f.text]]]
}{
	^field_44[
		$.field_61[
			$.field_24[$field_24]
			$.status[$f.status]
			$.text[$f.text]
		]
	]
}
